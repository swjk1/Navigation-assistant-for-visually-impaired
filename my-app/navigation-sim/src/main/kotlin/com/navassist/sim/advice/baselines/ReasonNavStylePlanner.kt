package com.navassist.sim.advice.baselines

import com.navassist.navcore.geometry.GeometryUtils
import com.navassist.navcore.geometry.Vec2
import com.navassist.navcore.strategy.LongTermPlanner
import com.navassist.navcore.strategy.OutcomeStatus
import com.navassist.navcore.strategy.PlannerContext
import com.navassist.navcore.strategy.Skill
import com.navassist.navcore.strategy.StrategicSubgoal
import com.navassist.navcore.world.LandmarkKind
import com.navassist.navcore.world.LandmarkView
import com.navassist.sim.advice.OpenAiClient
import com.navassist.sim.bench.ModelUsage
import com.navassist.sim.bench.ModelUsageSource
import kotlin.math.abs

/**
 * ReasonNav (Chandaka and others, 2025, arXiv 2509.21189), on what this robot has perceived: a memory bank of
 * indexed landmarks - doors, signs and frontiers - from which a model picks the next to visit, and an action
 * for each kind: go to a door and read its plate, go to a sign and read it, go to a frontier.
 *
 * With no [client], the nearest unvisited landmark is picked: the paper's own ablation, a free control.
 * Ours is text only, without the paper's map image, and the simulator has no people to ask.
 */
class ReasonNavStylePlanner(
    client: OpenAiClient? = null,
    /** Picks among observed places in place of the nearest: for measuring what perfect answers would be worth. */
    private val chooser: ((List<Vec2>) -> Int)? = null,
) : LongTermPlanner, ModelUsageSource {
    internal data class Entry(val id: String, val index: Int, val type: String, val at: Vec2, val label: String?, val distance: Float, val visited: Boolean, val hasPlate: Boolean)

    private val asker = client?.let { ModelAsker(it) }
    private val indices = LinkedHashMap<String, Int>()
    private val visited = HashSet<String>()
    private val visitedFrontiers = ArrayList<Vec2>()
    private var heading: Entry? = null

    override fun modelUsage(): ModelUsage = asker?.usage ?: ModelUsage()

    override fun reset() {
        indices.clear()
        visited.clear()
        visitedFrontiers.clear()
        heading = null
        asker?.reset()
    }

    override fun decide(context: PlannerContext): StrategicSubgoal? {
        if (context.destinationVerified) return null
        context.targetLandmarks.firstOrNull { it !in context.refuted }?.let {
            if (context.active?.skill == Skill.VERIFY_DESTINATION && context.active?.targetId == it) return null
            return StrategicSubgoal("", Skill.VERIFY_DESTINATION, it, purpose = "read the observed goal plate")
        }
        if (context.snapshot.targetPosition != null) return null
        // Finish the chosen behavior before selecting another index. A new landmark otherwise
        // causes a replan and repeatedly supersedes door inspections before they can read a plate.
        if (context.active != null) return null
        // Whatever came of it, a place headed for has been tried. Frontier IDs change between detection
        // passes, so a frontier is remembered by where it was.
        val last = heading
        heading = null
        last?.let { if (it.type == "frontier") visitedFrontiers += it.at else visited += it.id }
        for (o in context.outcomes) o.targetId?.let { if (o.skill != Skill.EXPLORE_FRONTIER && o.status != OutcomeStatus.SUPERSEDED) visited += it }

        // Walked up to a door to find its plate: face the door, so that the camera can see it.
        if (last != null && last.type == "door" && !last.hasPlate && context.outcomes.lastOrNull()?.status == OutcomeStatus.SUCCEEDED) {
            val pose = context.snapshot.pose
            val turn = GeometryUtils.angleDifference(pose.yawRadians, (last.at - pose.position2D).yawRadians())
            if (abs(turn) > GeometryUtils.degreesToRadians(20f)) return StrategicSubgoal("", Skill.ROTATE_IN_PLACE, angleRadians = turn, purpose = "face door #${last.index}", maxDurationMillis = 10_000)
        }

        val memory = entries(context)
        val open = memory.filter { !it.visited }
        if (open.isEmpty()) return null
        val selected = when {
            chooser != null -> open[chooser.invoke(open.map { it.at })]
            asker == null -> open.minBy { it.distance }
            else -> {
                val choice = asker.choose(prompt(context, memory), open.map { it.index.toString() }) ?: return null
                open.first { it.index.toString() == choice }
            }
        }
        heading = selected
        val skill = when {
            selected.type == "frontier" -> Skill.EXPLORE_FRONTIER
            selected.type == "sign" -> Skill.INSPECT_SIGN
            // A door whose plate has not been seen has nothing to read from afar: walk up to it.
            selected.hasPlate -> Skill.INSPECT_ROOM_LABEL
            else -> Skill.GO_TO_LANDMARK
        }
        // A frontier that stays unexplained once reached is not waited at.
        val time = if (skill == Skill.EXPLORE_FRONTIER) 3_000 + (selected.distance / WALK_METERS_PER_SECOND * 1000).toLong() else 45_000
        return StrategicSubgoal("", skill, selected.id, purpose = "visit ${selected.type} #${selected.index}", maxDurationMillis = time)
    }

    private fun entries(context: PlannerContext): List<Entry> = buildList {
        val landmarks = (context.snapshot.landmarks + context.snapshot.unreadSigns).distinctBy { it.id }
        // A door and its plate are one landmark to the paper's memory; and a plate glimpsed from afar, placed
        // a metre out, is the same plate once it has been read.
        val read = landmarks.filter { it.kind == LandmarkKind.PLATE && it.label != null }
        val plates = landmarks.filter { it.kind == LandmarkKind.PLATE && (it.label != null || read.none { r -> r.position.distanceTo(it.position) <= SAME_DOOR_METERS }) }
        fun put(l: LandmarkView, type: String, hasPlate: Boolean) =
            add(Entry(l.id, index(l.id), type, l.position, l.label, l.distanceMeters, l.label != null || l.id in visited, hasPlate))
        for (l in landmarks) when (l.kind) {
            LandmarkKind.SIGN -> put(l, "sign", hasPlate = true)
            LandmarkKind.PLATE -> if (l in plates) put(l, "door", hasPlate = true)
            LandmarkKind.DOOR -> if (plates.none { it.position.distanceTo(l.position) <= SAME_DOOR_METERS }) put(l, "door", hasPlate = false)
            else -> Unit
        }
        for (f in context.snapshot.frontiers) {
            add(Entry(f.id, index(f.id), "frontier", f.centroid, null, f.distanceMeters, f.distanceMeters <= HERE_METERS || visitedFrontiers.any { it.distanceTo(f.centroid) <= SAME_FRONTIER_METERS }, hasPlate = false))
        }
    }

    private fun index(id: String): Int = indices.getOrPut(id) { indices.size + 1 }

    internal fun prompt(context: PlannerContext, entries: List<Entry>): String = buildString {
        val here = context.snapshot.pose.position2D
        appendLine("A robot is looking for ${context.snapshot.goal.description} in a building it has never seen. It has no map.")
        appendLine("Its memory bank lists the landmarks seen so far: doors (with the room number where read), signs, and frontiers, which are openings to unexplored space.")
        appendLine("Rooms usually follow a numbering pattern: numbers rise or fall along a corridor, odd and even may face each other, and a wing may have its own block of numbers.")
        appendLine("Going to an unvisited door or sign reads it; going to a frontier explores beyond it. Walking costs time, and passing a door usually reads it too.")
        appendLine("Axes in metres: east is +x, north is +z. The robot is at x %.1f, z %.1f.".format(here.x, here.z))
        appendLine("index,type,x,z,label,visited,metres away")
        for (e in entries) appendLine("%d,%s,%.1f,%.1f,%s,%s,%.0f".format(e.index, e.type, e.at.x, e.at.z, e.label ?: if (e.type == "frontier") "-" else "unread", if (e.visited) "yes" else "no", e.distance))
        append("Which unvisited index should the robot go to next, to reach the goal soonest?")
    }

    private companion object {
        const val SAME_DOOR_METERS = 1.5f
        const val SAME_FRONTIER_METERS = 1.5f
        /** An opening this close is where the robot stands: there is nothing to walk to. */
        const val HERE_METERS = 1f
        const val WALK_METERS_PER_SECOND = 0.9f
    }
}
