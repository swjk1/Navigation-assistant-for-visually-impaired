package com.navassist.sim.bench.designs

import com.navassist.sim.SimSettings

/**
 * Conditions a design is tested under, such as a different plate miss rate.
 * Merged into [com.navassist.sim.bench.Designs.modifiers], so each stacks on any design with "+".
 * Owned by task 3 (projectx/README.md section 5); a name may be registered only once.
 */
object EvalModifiers {
    val modifiers: Map<String, (SimSettings) -> SimSettings> = mapOf()
}
