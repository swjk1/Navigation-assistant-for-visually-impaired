package com.navassist.sim.advice.baselines

import com.navassist.navcore.strategy.*
import com.navassist.navcore.world.LandmarkKind
import com.navassist.sim.advice.OpenAiClient

/** ReasonNav's indexed landmark memory and per-type actions, using only the partial snapshot. */
class ReasonNavStylePlanner(private val client: OpenAiClient? = null) : LongTermPlanner {
    private data class Entry(val id: String, val index: Int, val type: String, val x: Float, val z: Float, val label: String?, val distance: Float)
    private val indices = LinkedHashMap<String, Int>()
    private val memory = LinkedHashMap<String, Entry>()
    private val visited = HashSet<String>()
    private var scannedFrontier: String? = null
    var failedReplies = 0
        private set

    override fun reset() {
        indices.clear()
        memory.clear()
        visited.clear()
        scannedFrontier = null
        failedReplies = 0
    }

    override fun decide(context: PlannerContext): StrategicSubgoal? {
        if (context.destinationVerified) return null
        context.targetLandmarks.firstOrNull { it !in context.refuted }?.let {
            return StrategicSubgoal("", Skill.VERIFY_DESTINATION, it, purpose = "read the observed goal plate")
        }
        if (context.snapshot.targetPosition != null) return null
        // Finish the chosen behavior before selecting another index. A new landmark otherwise
        // causes a replan and repeatedly supersedes door inspections before they can read a plate.
        if (context.active != null) return null
        for (outcome in context.outcomes) {
            val id = outcome.targetId ?: continue
            if (outcome.status != OutcomeStatus.SUPERSEDED) visited += id
        }
        val finished = context.outcomes.lastOrNull()
        if (finished?.skill == Skill.EXPLORE_FRONTIER && finished.status == OutcomeStatus.SUCCEEDED &&
            scannedFrontier != finished.subgoalId
        ) {
            scannedFrontier = finished.subgoalId
            return StrategicSubgoal("", Skill.SCAN_INTERSECTION, purpose = "look all around after frontier exploration")
        }
        val observed = entries(context)
        for (entry in observed) memory[entry.id] = entry
        val entries = observed.filter { it.id !in visited && (it.type == "frontier" || it.label == null) }
        if (entries.isEmpty()) return null
        val selected = if (client == null) entries.minBy { it.distance } else {
            val choice = modelChoice(client, prompt(context, memory.values.toList()), entries.map { it.index.toString() })
            if (choice == null) { failedReplies++; return null }
            entries.firstOrNull { it.index.toString() == choice } ?: return null
        }
        if (context.active?.targetId == selected.id) return null
        val skill = when (selected.type) {
            "frontier" -> Skill.EXPLORE_FRONTIER
            "sign" -> Skill.INSPECT_SIGN
            else -> Skill.INSPECT_ROOM_LABEL
        }
        return StrategicSubgoal("", skill, selected.id, purpose = "visit ${selected.type} #${selected.index}",
            maxDurationMillis = if (skill == Skill.EXPLORE_FRONTIER) 20_000 else 45_000)
    }

    private fun entries(context: PlannerContext): List<Entry> = buildList {
        for (f in context.snapshot.frontiers) add(Entry(f.id, index(f.id), "frontier", f.centroid.x, f.centroid.z, null, f.distanceMeters))
        for (l in context.snapshot.landmarks + context.snapshot.unreadSigns) {
            val type = when (l.kind) {
                LandmarkKind.SIGN -> "sign"
                LandmarkKind.DOOR, LandmarkKind.PLATE -> "door"
                else -> continue
            }
            if (none { it.id == l.id }) add(Entry(l.id, index(l.id), type, l.position.x, l.position.z, l.label, l.distanceMeters))
        }
    }

    private fun index(id: String): Int = indices.getOrPut(id) { indices.size + 1 }

    private fun prompt(context: PlannerContext, entries: List<Entry>): String = buildString {
        append("You are a robot seeking ${context.snapshot.goal.description}. Choose one unvisited landmark index. ")
        append("Consider room number ranges and whether numbers rise or fall along a corridor. ")
        append("North is +z; east is +x. The map below is the observed landmark map, north up. ")
        append("No unseen building geometry is supplied.\n")
        append("Robot x=${context.snapshot.pose.position2D.x}, z=${context.snapshot.pose.position2D.z}.\n")
        append("JSON memory bank:\n[")
        entries.forEachIndexed { i, e ->
            if (i > 0) append(',')
            append("{\"index\":${e.index},\"type\":\"${e.type}\",\"x\":${e.x},\"z\":${e.z},")
            append("\"label\":\"${e.label.orEmpty().replace("\\", "\\\\").replace("\"", "\\\"")}\",\"visited\":${e.id in visited}}")
        }
        append("]")
    }
}
