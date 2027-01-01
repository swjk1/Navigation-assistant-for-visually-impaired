package com.navassist.sim.advice.baselines

import com.navassist.navcore.geometry.Vec2
import com.navassist.navcore.strategy.*
import com.navassist.navcore.world.FrontierView
import com.navassist.navcore.world.LandmarkKind
import com.navassist.sim.advice.OpenAiClient
import kotlin.math.floor

/** Follow the Signs' relative-region confidence update on the observed part of the engine frame. */
class FollowTheSignsPlanner(
    private val client: OpenAiClient? = null,
    private val alpha: Float = 0.85f,
    private val cellMeters: Float = 2f,
    private val queryIntervalMillis: Long = 10_000,
) : LongTermPlanner, GoalBeliefSource {
    private val confidence = HashMap<Pair<Int, Int>, Float>()
    private val failedFrontiers = ArrayList<Vec2>()
    private val requested = HashMap<String, Vec2>()
    private var processedOutcomes = 0
    private var lastQuery = Long.MIN_VALUE
    var failedReplies = 0
        private set

    override fun reset() {
        confidence.clear()
        failedFrontiers.clear()
        requested.clear()
        processedOutcomes = 0
        lastQuery = Long.MIN_VALUE
        failedReplies = 0
    }

    override fun decide(context: PlannerContext): StrategicSubgoal? {
        if (context.destinationVerified) return null
        for (outcome in context.outcomes.drop(processedOutcomes)) {
            if (outcome.skill == Skill.EXPLORE_FRONTIER && outcome.status != OutcomeStatus.SUCCEEDED) {
                outcome.targetId?.let(requested::get)?.let { failedFrontiers += it }
            }
        }
        processedOutcomes = context.outcomes.size
        context.targetLandmarks.firstOrNull { it !in context.refuted }?.let {
            return StrategicSubgoal("", Skill.VERIFY_DESTINATION, it, purpose = "read the observed goal plate")
        }
        if (context.snapshot.targetPosition != null) return null
        if (failedFrontiers.size >= 2) return null // no route to the predicted region: resume ordinary frontier search
        // Frontier IDs are regenerated as the map grows. Let the executor finish its tracked
        // frontier instead of replacing it every time the planner is consulted.
        if (context.active?.skill == Skill.EXPLORE_FRONTIER) return null
        val frontiers = context.snapshot.frontiers.filter { f ->
            f.distanceMeters <= 12f && failedFrontiers.none { it.distanceTo(f.centroid) < 3f }
        }
        if (frontiers.isEmpty()) return null
        if (lastQuery == Long.MIN_VALUE || context.snapshot.nowMillis - lastQuery >= queryIntervalMillis) {
            lastQuery = context.snapshot.nowMillis
            val direction = client?.let { modelChoice(it, prompt(context), DIRECTIONS) } ?: if (client == null) ruleDirection(context) else null
            if (direction == null && client != null) failedReplies++
            if (direction != null) update(context, direction) else decay()
        }
        val chosen = frontiers.maxWithOrNull(compareBy<FrontierView> { confidence[cell(it.centroid)] ?: 0f }
            .thenBy { -it.distanceMeters }) ?: return null
        if ((confidence[cell(chosen.centroid)] ?: 0f) <= 0f) return null // tactical nearest-frontier fallback
        if (context.active?.targetId == chosen.id) return null
        requested[chosen.id] = chosen.centroid
        return StrategicSubgoal("", Skill.EXPLORE_FRONTIER, chosen.id, purpose = "follow high-confidence goal region", maxDurationMillis = 8_000)
    }

    override fun goalBelief(context: PlannerContext): GoalBelief? = GoalBelief.normalised(
        confidence.entries.filter { it.value > 0f }.map { (cell, weight) ->
            WeightedPlace(Vec2((cell.first + 0.5f) * cellMeters, (cell.second + 0.5f) * cellMeters), context.snapshot.floor, weight)
        },
    )

    internal fun update(context: PlannerContext, direction: String) {
        decay()
        val here = context.snapshot.pose.position2D
        val points = context.snapshot.frontiers.map { it.centroid } + context.snapshot.landmarks.map { it.position } + here
        val minX = floor(points.minOf { it.x } / cellMeters).toInt() - MARGIN_CELLS
        val maxX = floor(points.maxOf { it.x } / cellMeters).toInt() + MARGIN_CELLS
        val minZ = floor(points.minOf { it.z } / cellMeters).toInt() - MARGIN_CELLS
        val maxZ = floor(points.maxOf { it.z } / cellMeters).toInt() + MARGIN_CELLS
        for (x in minX..maxX) for (z in minZ..maxZ) {
            val p = Vec2((x + 0.5f) * cellMeters, (z + 0.5f) * cellMeters)
            if (inRegion(p, here, direction)) confidence[x to z] = (confidence[x to z] ?: 0f) + 1f
        }
        // A plate already read as another room rules out its own cell.
        context.snapshot.landmarks.filter { it.kind == LandmarkKind.PLATE && it.readCount > 0 && it.id !in context.targetLandmarks }
            .forEach { confidence.remove(cell(it.position)) }
    }

    private fun decay() {
        confidence.replaceAll { _, value -> value * alpha }
        confidence.entries.removeIf { it.value < 0.001f }
    }

    private fun cell(p: Vec2) = floor(p.x / cellMeters).toInt() to floor(p.z / cellMeters).toInt()

    private fun inRegion(p: Vec2, here: Vec2, direction: String) = when (direction) {
        "east" -> p.x > here.x
        "west" -> p.x < here.x
        "north" -> p.z > here.z
        "south" -> p.z < here.z
        else -> false
    }

    private fun ruleDirection(context: PlannerContext): String? {
        val target = (context.snapshot.goal as? com.navassist.navcore.semantic.NavigationTarget.Room)?.number ?: return null
        val reads = context.snapshot.landmarks.mapNotNull { landmark ->
            val n = landmark.label?.filter { it.isDigit() }?.toIntOrNull()
            if (landmark.kind == LandmarkKind.PLATE && landmark.readCount > 0 && n != null) n to landmark.position else null
        }
        if (reads.size < 2) return null
        val low = reads.minBy { it.first }
        val high = reads.maxBy { it.first }
        if (low.first == high.first) return null
        val towardsHigh = target > (low.first + high.first) / 2f
        val delta = if (towardsHigh) high.second - low.second else low.second - high.second
        return if (kotlin.math.abs(delta.x) > kotlin.math.abs(delta.z)) if (delta.x > 0) "east" else "west"
        else if (delta.z > 0) "north" else "south"
    }

    internal fun prompt(context: PlannerContext): String = buildString {
        append("Find ${context.snapshot.goal.description}. Engine map axes: north +z, east +x. ")
        append("Choose one likely goal region: north, south, east, west. Use only observations.\n")
        append("Robot: ${context.snapshot.pose.position2D}; observed landmarks:\n")
        for (l in context.snapshot.landmarks) append("${l.kind} ${l.label ?: "unread"} at ${l.position}\n")
        append("Observed frontiers:\n")
        for (f in context.snapshot.frontiers) append("${f.id} at ${f.centroid}\n")
    }

    companion object {
        private val DIRECTIONS = listOf("north", "south", "east", "west")
        private const val MARGIN_CELLS = 4
    }
}
