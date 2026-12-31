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

    val modifiers: Map<String, (SimSettings) -> SimSettings> = mapOf(
        "nohints" to { s -> s.copy(engineConfig = s.engineConfig.copy(weightSemantic = 0f)) },
        "fts" to { s -> modelUsed = true; Designs.withPlanner(s) { FollowTheSignsPlanner(Designs.openAi) } },
        "fts-rule" to { s -> Designs.withPlanner(s) { FollowTheSignsPlanner() } },
        "rnav" to { s -> modelUsed = true; Designs.withPlanner(s) { ReasonNavStylePlanner(Designs.openAi) } },
        "rnav-near" to { s -> Designs.withPlanner(s) { ReasonNavStylePlanner() } },
    )
}
