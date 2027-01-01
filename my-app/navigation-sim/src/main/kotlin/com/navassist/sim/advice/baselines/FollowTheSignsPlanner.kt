package com.navassist.sim.advice.baselines

import com.navassist.navcore.geometry.Vec2
import com.navassist.navcore.semantic.NavigationTarget
import com.navassist.navcore.semantic.PlannerHypothesis
import com.navassist.navcore.strategy.GoalBelief
import com.navassist.navcore.strategy.GoalBeliefSource
import com.navassist.navcore.strategy.LongTermPlanner
import com.navassist.navcore.strategy.PlannerContext
import com.navassist.navcore.strategy.Skill
import com.navassist.navcore.strategy.SteeringSource
import com.navassist.navcore.strategy.StrategicSubgoal
import com.navassist.navcore.strategy.WeightedPlace
import com.navassist.navcore.world.LandmarkKind
import com.navassist.sim.advice.OpenAiClient
import com.navassist.sim.bench.ModelUsage
import com.navassist.sim.bench.ModelUsageSource
import kotlin.math.abs
import kotlin.math.floor

/**
 * Follow the Signs (Cao, Kumar and Curtis, 2026, arXiv 2601.06652), on what this robot has perceived.
 *
 * Periodically a model names the region - one of four, relative to the robot - where the goal likely is. The
 * answer adds confidence to every cell on that side; confidence decays with each answer, and cells already
 * searched hold none. The robot heads for the centroid of the highest-confidence region, through whichever
 * frontier leads there, and explores as usual when there is no such region. Once the goal's own label has
 * been read, it goes straight to it.
 *
 * With no [client], a fixed rule on the numbers answers in the model's place: a free control.
 */
class FollowTheSignsPlanner(
    client: OpenAiClient? = null,
    private val alpha: Float = 0.9f,
    private val cellMeters: Float = 2f,
    private val queryIntervalMillis: Long = 10_000,
    /** Answers in place of the fixed rule: for tests, and for measuring what perfect answers would be worth. */
    private val answerer: ((PlannerContext) -> String?)? = null,
) : LongTermPlanner, GoalBeliefSource, SteeringSource, ModelUsageSource {
    private val asker = client?.let { ModelAsker(it) }
    private val confidence = HashMap<Pair<Int, Int>, Float>()
    private val searched = HashSet<Pair<Int, Int>>()
    private var lastQuery: Long? = null

    /** The latest answer, for diagnostics. */
    var lastAnswer: String? = null
        private set

    /** How often it was consulted while searching, and how often it had a region to offer. */
    var consulted = 0
        private set
    var steered = 0
        private set

    override fun modelUsage(): ModelUsage = asker?.usage ?: ModelUsage()

    override fun reset() {
        confidence.clear()
        searched.clear()
        lastQuery = null
        lastAnswer = null
        consulted = 0
        steered = 0
        asker?.reset()
    }

    override fun decide(context: PlannerContext): StrategicSubgoal? {
        if (context.destinationVerified) return null
        noteSearched(context)
        context.targetLandmarks.firstOrNull { it !in context.refuted }?.let {
            if (context.active?.skill == Skill.VERIFY_DESTINATION && context.active?.targetId == it) return null
            return StrategicSubgoal("", Skill.VERIFY_DESTINATION, it, purpose = "read the observed goal plate")
        }
        if (context.snapshot.targetPosition != null) return null
        val now = context.snapshot.nowMillis
        if (lastQuery?.let { now - it < queryIntervalMillis } != true) {
            // Nothing read yet: nothing for a model to reason from.
            if (context.snapshot.landmarks.any { it.label != null }) {
                lastQuery = now
                val direction = if (asker != null) asker.choose(prompt(context), DIRECTIONS) else (answerer ?: ::ruleDirection)(context)
                lastAnswer = direction
                if (direction != null) update(context, direction)
            }
        }
        return null
    }

    /** The centroid of the highest-confidence region, as one place to head for. */
    override fun steering(context: PlannerContext): List<PlannerHypothesis> {
        if (context.snapshot.targetPosition != null) return emptyList()
        consulted++
        val best = confidence.values.maxOrNull() ?: return emptyList()
        if (best <= 0f) return emptyList()
        var x = 0f; var z = 0f; var n = 0
        for ((cell, value) in confidence) if (value >= HIGH_REGION * best) { val p = centre(cell); x += p.x; z += p.z; n++ }
        val centroid = Vec2(x / n, z / n)
        // The region surrounds the robot: no guidance, as in the original.
        if (centroid.distanceTo(context.snapshot.pose.position2D) < cellMeters) return emptyList()
        steered++
        return listOf(PlannerHypothesis(centroid, cellMeters, 1f))
    }

    override fun goalBelief(context: PlannerContext): GoalBelief? = GoalBelief.normalised(
        confidence.entries.filter { it.value > 0f }.map { (cell, weight) -> WeightedPlace(centre(cell), context.snapshot.floor, weight) },
    )

    private fun noteSearched(context: PlannerContext) {
        val here = context.snapshot.pose.position2D
        for (dx in -1..1) for (dz in -1..1) searched += cell(Vec2(here.x + dx * cellMeters, here.z + dz * cellMeters))
        // A plate read as another room rules out its own cell.
        for (l in context.snapshot.landmarks) if (l.kind == LandmarkKind.PLATE && l.readCount > 0 && l.id !in context.targetLandmarks) searched += cell(l.position)
        for (c in searched) confidence.remove(c)
    }

    internal fun update(context: PlannerContext, direction: String) {
        confidence.replaceAll { _, value -> value * alpha }
        val here = context.snapshot.pose.position2D
        val points = context.snapshot.frontiers.map { it.centroid } + context.snapshot.landmarks.map { it.position } + here
        val margin = (MARGIN_METERS / cellMeters).toInt()
        val minX = floor(points.minOf { it.x } / cellMeters).toInt() - margin
        val maxX = floor(points.maxOf { it.x } / cellMeters).toInt() + margin
        val minZ = floor(points.minOf { it.z } / cellMeters).toInt() - margin
        val maxZ = floor(points.maxOf { it.z } / cellMeters).toInt() + margin
        for (x in minX..maxX) for (z in minZ..maxZ) {
            val c = x to z
            if (c !in searched && inRegion(centre(c), here, direction)) confidence[c] = (confidence[c] ?: 0f) + 1f
        }
        for (l in context.snapshot.landmarks) if (l.kind == LandmarkKind.PLATE && l.readCount > 0 && l.id !in context.targetLandmarks) confidence.remove(cell(l.position))
    }

    private fun centre(c: Pair<Int, Int>) = Vec2((c.first + 0.5f) * cellMeters, (c.second + 0.5f) * cellMeters)
    private fun cell(p: Vec2) = floor(p.x / cellMeters).toInt() to floor(p.z / cellMeters).toInt()

    private fun inRegion(p: Vec2, here: Vec2, direction: String) = when (direction) {
        "east" -> p.x > here.x
        "west" -> p.x < here.x
        "north" -> p.z > here.z
        "south" -> p.z < here.z
        else -> false
    }

    /** Numbers as a line along the axis they vary most on: which side of the robot the goal's number falls. */
    internal fun ruleDirection(context: PlannerContext): String? {
        val target = (context.snapshot.goal as? NavigationTarget.Room)?.number ?: return null
        val reads = context.snapshot.landmarks.filter { it.kind == LandmarkKind.PLATE && it.readCount > 0 }
            .mapNotNull { l -> l.label?.filter(Char::isDigit)?.takeIf { it.length == target.toString().length }?.toInt()?.let { it to l.position } }
            .sortedBy { abs(it.first - target) }.take(NEAREST_NUMBERS)
        if (reads.size < 2) return null
        val n = reads.map { it.first.toFloat() }.average().toFloat()
        val at = Vec2(reads.map { it.second.x }.average().toFloat(), reads.map { it.second.z }.average().toFloat())
        val nn = reads.sumOf { ((it.first - n) * (it.first - n)).toDouble() }.toFloat()
        if (nn <= 0f) return null
        val perNumber = Vec2(reads.sumOf { ((it.first - n) * (it.second.x - at.x)).toDouble() }.toFloat() / nn, reads.sumOf { ((it.first - n) * (it.second.z - at.z)).toDouble() }.toFloat() / nn)
        val to = at + perNumber * (target - n) - context.snapshot.pose.position2D
        return if (abs(to.x) > abs(to.z)) (if (to.x > 0) "east" else "west") else (if (to.z > 0) "north" else "south")
    }

    internal fun prompt(context: PlannerContext): String = buildString {
        fun at(p: Vec2) = "(x %.0f, z %.0f)".format(p.x, p.z)
        appendLine("A robot is looking for ${context.snapshot.goal.description} in a building it has never seen. It has no map.")
        appendLine("Rooms usually follow a numbering pattern: numbers rise or fall along a corridor, odd and even may face each other, and a wing may have its own block of numbers.")
        appendLine("Axes in metres: east is +x, west is -x, north is +z, south is -z.")
        appendLine("The robot is at ${at(context.snapshot.pose.position2D)}.")
        appendLine("Labels read so far:")
        for (l in context.snapshot.landmarks.filter { it.label != null }.sortedBy { it.label }) appendLine("- ${if (l.kind == LandmarkKind.PLATE) "room" else "sign"} ${l.label} at ${at(l.position)}")
        appendLine("Unexplored openings: " + context.snapshot.frontiers.joinToString("; ") { at(it.centroid) }.ifEmpty { "none in view" })
        append("Relative to the robot, which region most likely holds the goal: north, south, east or west?")
    }

    companion object {
        private val DIRECTIONS = listOf("north", "south", "east", "west")
        /** Cells within this share of the best form the highest-confidence region. */
        private const val HIGH_REGION = 0.9f
        private const val MARGIN_METERS = 8f
        private const val NEAREST_NUMBERS = 6
    }
}
