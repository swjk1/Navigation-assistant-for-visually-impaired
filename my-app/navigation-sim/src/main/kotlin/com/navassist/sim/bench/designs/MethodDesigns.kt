package com.navassist.sim.bench.designs

import com.navassist.sim.SimSettings

/**
 * The new method and its ablations.
 * Merged into [com.navassist.sim.bench.Designs.modifiers], so each stacks on any design with "+".
 * Owned by task 1 (projectx/README.md section 5); a name may be registered only once.
 */
object MethodDesigns {
    val modifiers: Map<String, (SimSettings) -> SimSettings> = mapOf()
}
