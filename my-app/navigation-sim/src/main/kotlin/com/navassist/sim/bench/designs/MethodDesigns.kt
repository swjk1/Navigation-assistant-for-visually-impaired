package com.navassist.sim.bench.designs

import com.navassist.navcore.NavigationConfig
import com.navassist.sim.SimSettings

/**
 * The new method and its ablations.
 * Merged into [com.navassist.sim.bench.Designs.modifiers], so each stacks on any design with "+".
 * Owned by task 1 (projectx/README.md section 5); a name may be registered only once.
 */
object MethodDesigns {

    private fun engine(change: (NavigationConfig) -> NavigationConfig): (SimSettings) -> SimSettings =
        { s -> s.copy(engineConfig = change(s.engineConfig)) }

    val modifiers: Map<String, (SimSettings) -> SimSettings> = mapOf(
        // Turn to face a plate read in passing, and place it by LiDAR once two readings agree.
        "facing" to engine { it.copy(inspectsDoors = true) },
        // The arrival controller: that, and stopping where the numbering expects the destination.
        "arrive" to engine { it.copy(inspectsDoors = true, expectedDoorLookMeters = 2.5f) },
    )
}
