package com.navassist.sim.bench.designs

import com.navassist.sim.SimSettings

/**
 * Reimplementations of published methods.
 * Merged into [com.navassist.sim.bench.Designs.modifiers], so each stacks on any design with "+".
 * Owned by task 2 (projectx/README.md section 5); a name may be registered only once.
 */
object BaselineDesigns {
    val modifiers: Map<String, (SimSettings) -> SimSettings> = mapOf()
}
