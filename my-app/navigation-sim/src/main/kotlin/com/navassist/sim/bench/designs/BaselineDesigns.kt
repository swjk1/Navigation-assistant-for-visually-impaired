package com.navassist.sim.bench.designs

import com.navassist.sim.SimSettings
import com.navassist.sim.advice.baselines.FollowTheSignsPlanner
import com.navassist.sim.advice.baselines.ReasonNavStylePlanner
import com.navassist.sim.bench.Designs

/**
 * Reimplementations of published methods.
 * Merged into [com.navassist.sim.bench.Designs.modifiers], so each stacks on any design with "+".
 * Owned by task 2 (projectx/README.md section 5); a name may be registered only once.
 */
object BaselineDesigns {
    private var modelUsed = false

    init {
        Runtime.getRuntime().addShutdownHook(Thread {
            if (modelUsed) {
                println(Designs.openAi.report())
                println("Baseline Responses dry-run estimate: $%.4f".format(Designs.openAi.dryRunEstimateUsd(decisionsShare = 0.0)))
            }
        })
    }

    /**
     * A planner that steers the tactical layer's exploration towards its region, all trip long. B1's own
     * numbering hints are off, so that the published method is what does the reasoning.
     */
    private fun steered(s: SimSettings, planner: () -> FollowTheSignsPlanner): SimSettings =
        Designs.withPlanner(s, planner).let { it.copy(engineConfig = it.engineConfig.copy(beliefSteers = true, weightSemantic = 0f)) }

    /** A planner that directs every move itself: a place beyond the local map is reached over the walked graph. */
    private fun directed(s: SimSettings, planner: () -> ReasonNavStylePlanner): SimSettings =
        Designs.withPlanner(s, planner).let { it.copy(engineConfig = it.engineConfig.copy(subgoalsRecover = true, weightSemantic = 0f)) }

    val modifiers: Map<String, (SimSettings) -> SimSettings> = mapOf(
        "nohints" to { s -> s.copy(engineConfig = s.engineConfig.copy(weightSemantic = 0f)) },
        "fts" to { s -> modelUsed = true; steered(s) { FollowTheSignsPlanner(Designs.openAi) } },
        "fts-rule" to { s -> steered(s) { FollowTheSignsPlanner() } },
        "rnav" to { s -> modelUsed = true; directed(s) { ReasonNavStylePlanner(Designs.openAi) } },
        "rnav-near" to { s -> directed(s) { ReasonNavStylePlanner() } },
    )
}
