package com.navassist.navcore.strategy

import com.navassist.navcore.geometry.Vec2
import kotlin.math.abs

/**
 * Where a planner believes the destination is: a probability for each of a set of places, and
 * [elsewhere] for everywhere not among them. Together they sum to 1. The shared form in which every
 * method's belief is scored against the truth, so that no method is judged on its own terms.
 */
data class GoalBelief(val places: List<WeightedPlace>, val elsewhere: Float) {
    init {
        require(elsewhere >= 0f && places.all { it.weight >= 0f }) { "a negative or undefined weight" }
        val total = places.sumOf { it.weight.toDouble() } + elsewhere
        require(abs(total - 1.0) < SUM_TOLERANCE) { "weights sum to $total, not 1" }
    }

    companion object {
        private const val SUM_TOLERANCE = 1e-3

        /** The belief proportional to [places] and [elsewhere]; null when there is no weight to share out. */
        fun normalised(places: List<WeightedPlace>, elsewhere: Float = 0f): GoalBelief? {
            val total = places.sumOf { it.weight.toDouble() } + elsewhere
            if (!(total > 0.0) || total.isInfinite()) return null
            return GoalBelief(places.map { it.copy(weight = (it.weight / total).toFloat()) }, (elsewhere / total).toFloat())
        }
    }
}

/**
 * One place the destination may be. [position] is in the engine's own frame; [floor] is the floor's
 * label as the agent has read it, or null for the floor it is on. [beyond] marks a way on: the
 * destination may be somewhere past it, not at it.
 */
data class WeightedPlace(val position: Vec2, val floor: String?, val weight: Float, val beyond: Boolean = false)

/**
 * A planner that names regions to head for and leaves the frontier to the tactical layer: the highest
 * confidence region of a published method, say. Used only with NavigationConfig.beliefSteers, in place
 * of the peaks of [GoalBeliefSource.goalBelief].
 */
interface SteeringSource {
    fun steering(context: PlannerContext): List<com.navassist.navcore.semantic.PlannerHypothesis>
}

/** A planner that can say where it believes the destination is. */
interface GoalBeliefSource {
    /**
     * The belief now, or null when there is none to give. Asking must change nothing: no state, and
     * no draw from a random stream the run shares, since evaluation asks at moments the run does not.
     */
    fun goalBelief(context: PlannerContext): GoalBelief?
}
