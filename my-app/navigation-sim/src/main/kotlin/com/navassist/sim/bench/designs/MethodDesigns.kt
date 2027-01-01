package com.navassist.sim.bench.designs

import com.navassist.navcore.NavigationConfig
import com.navassist.navcore.belief.AddressBelief
import com.navassist.navcore.strategy.AddressPlanner
import com.navassist.sim.SimSettings

/**
 * The new method and its ablations.
 * Merged into [com.navassist.sim.bench.Designs.modifiers], so each stacks on any design with "+".
 * Owned by task 1 (projectx/README.md section 5); a name may be registered only once.
 */
object MethodDesigns {

    private fun engine(change: (NavigationConfig) -> NavigationConfig): (SimSettings) -> SimSettings =
        { s -> s.copy(engineConfig = change(s.engineConfig)) }

    /**
     * The method: the arrival controller, and planning by the belief about the destination's address. The
     * belief chooses the floor and the door to stop at; the way between them is left to the tactics.
     */
    private fun address(
        s: SimSettings,
        arrives: Boolean = true,
        comparesMoves: Boolean = true,
        usesLooks: Boolean = true,
        looksBack: Boolean = false,
        steers: Boolean = false,
    ) = s.copy(
        longTermPlanner = { AddressPlanner(AddressBelief(usesLooks = usesLooks), comparesMoves, looksBack) },
        perception = s.perception.copy(reportUnreadable = true),
        engineConfig = s.engineConfig.copy(
            inspectsDoors = arrives, expectedDoorLookMeters = if (arrives) 2.5f else 0f,
            beliefSteers = true, weightPlanner = if (steers) s.engineConfig.weightPlanner else 0f,
            liftStaysOrArrives = true, subgoalsRecover = true,
        ),
    )

    val modifiers: Map<String, (SimSettings) -> SimSettings> = mapOf(
        // Turn to face a plate read in passing, and place it by LiDAR once two readings agree.
        "facing" to engine { it.copy(inspectsDoors = true) },
        // The arrival controller: that, and stopping where the numbering expects the destination.
        "arrive" to engine { it.copy(inspectsDoors = true, expectedDoorLookMeters = 2.5f) },
        // Navigation fixes the method needs and any planner may have, so that a comparison is not about them.
        "recover" to engine { it.copy(subgoalsRecover = true) },

        "addr" to { s -> address(s) },
        // One part short: no arrival controller; a fixed rule for when to ride; looks that read nothing ignored.
        "addr-noarrive" to { s -> address(s, arrives = false) },
        "addr-nomoves" to { s -> address(s, comparesMoves = false) },
        "addr-nolook" to { s -> address(s, usesLooks = false) },
        // Tried and left out, kept so that the finding can be reproduced: going back to a door passed
        // unread, and pulling exploration towards the belief.
        "addr-back" to { s -> address(s, looksBack = true) },
        "addr-steer" to { s -> address(s, steers = true) },
    )
}
