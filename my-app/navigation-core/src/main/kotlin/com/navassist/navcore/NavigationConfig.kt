package com.navassist.navcore

/**
 * Every tunable parameter of the navigation engine lives here.
 *
 * Rationale: the algorithms below must not contain scattered magic numbers, and the Android /
 * future iOS adapters must be able to tune the engine without touching core logic.
 */
data class NavigationConfig(
    // ---------------------------------------------------------------- occupancy grid
    /** Side length of one grid cell, in metres. */
    val gridResolutionMeters: Float = 0.10f,
    /** Side length of the rolling local grid, in metres (so 12 m / 0.10 m = 120x120 cells). */
    val gridSizeMeters: Float = 12f,
    /**
     * The grid re-centres on the device once the device drifts further than this from the current
     * grid centre. Keeps the local map small while the user walks across a building.
     *
     * Together with the grid size this bounds how far ahead depth can be integrated (see
     * NavigationEngine.integrationRangeMeters): the user can be this far from the centre, and
     * depth reaching the window's edge hides the frontier that says "the corridor continues".
     */
    val gridRecenterThresholdMeters: Float = 1.0f,

    // ---------------------------------------------------------------- occupancy evidence (log odds)
    val logOddsHit: Float = 0.85f,
    val logOddsMiss: Float = -0.45f,
    val logOddsMin: Float = -4.0f,
    val logOddsMax: Float = 4.0f,
    /** Above this the cell is reported OCCUPIED. */
    val logOddsOccupiedThreshold: Float = 0.9f,
    /** Below this the cell is reported FREE. */
    val logOddsFreeThreshold: Float = -0.5f,
    /**
     * Floor evidence against a cell that is already OCCUPIED counts at this fraction.
     *
     * A 10 cm cell at the foot of a wall holds both the wall and a strip of floor in front of it,
     * and at shallow viewing angles most frames see only that floor strip while wall returns are
     * sparse. At full strength the floor wins and walls erode from their far ends into holes the
     * planner will happily aim at. An obstacle return is the more specific evidence; the floor
     * still clears a moved obstacle, just after a few more looks.
     */
    val logOddsMissOnOccupiedScale: Float = 0.33f,

    // ---------------------------------------------------------------- temporal decay
    /**
     * Per-second multiplicative decay applied to evidence that has NOT yet decided a cell either
     * way, clearing stray single returns before they can be mistaken for structure.
     *
     * Cells that did reach FREE or OCCUPIED are not decayed at all: a wall does not stop existing
     * because the user looked away, and only the narrow sensor cone could ever re-confirm it.
     * A moved obstacle is cleared by looking through it instead (see OccupancyGrid.applyDecay).
     */
    val decayPerSecondUnconfirmed: Float = 0.80f,

    // ---------------------------------------------------------------- depth handling
    /** Sample every Nth depth pixel (handled by the platform adapter, surfaced here for tuning). */
    val depthSampleStride: Int = 3,
    /** Depth samples further than this are discarded: accuracy degrades badly with range. */
    val maxDepthMeters: Float = 6.0f,
    /** Depth samples closer than this are discarded (lens/holder artefacts). */
    val minDepthMeters: Float = 0.3f,
    /**
     * Obstacles are only marked within this horizontal range; floor still carves free space out
     * to [maxDepthMeters].
     *
     * Depth error grows with the square of range. By 5-6 m it is tens of centimetres, and a floor
     * return seen at a shallow angle lands 10+ cm above the floor often enough to be taken for an
     * obstacle - a corridor then fills with phantom walls exactly where its frontier is. An
     * obstacle further away than this is re-observed, accurately, long before the user reaches it.
     * (ROS costmaps split obstacle range from clearing range for the same reason.)
     */
    val maxObstacleRangeMeters: Float = 4.0f,
    /** Upper bound on points fed into the engine per frame. */
    val maxPointsPerFrame: Int = 6000,

    /** Distance at which a frontier's distance term reaches 1 (FrontierScorer). */
    val frontierDistanceScaleMeters: Float = 6f,

    // ---------------------------------------------------------------- 2D LiDAR (NavigationFrame.lidar)
    /**
     * Returns closer than this are dropped: the harness, the wearer's arms. Returns further than
     * [lidarMaxRangeMeters], or past the edge of the rolling window, are dropped as well.
     */
    val lidarMinRangeMeters: Float = 0.15f,
    val lidarMaxRangeMeters: Float = 12f,
    /**
     * A LiDAR return marks its cell occupied. The scan plane is at chest height, so this sees
     * walls, door frames and columns, never anything entirely below or above the plane.
     */
    val lidarMarksObstacles: Boolean = true,
    /**
     * The cells a beam crossed before its return count as free for planning and frontier choice
     * (OccupancyGrid.isPlaneClear), never as floor seen. False ignores everything but returns.
     */
    val lidarClearsPlane: Boolean = true,
    /**
     * A numbered room plate read without depth - legible at a grazing angle, where depth returns
     * nothing - is placed where the LiDAR beam on its bearing met the wall, instead of guessed
     * [glimpseRangeMeters] along it. Plates hang on walls; the scan plane meets the wall below them.
     */
    val lidarPlacesReadings: Boolean = false,
    /** How far off the reading's bearing the placing return may lie. */
    val lidarPlaceToleranceDegrees: Float = 1.5f,
    /** Plates are legible only from a few metres: a return further than this places nothing. */
    val lidarPlaceMaxMeters: Float = 6f,
    /**
     * Frontiers follow what the CAMERA has seen, not the LiDAR. A LiDAR maps a corridor's air in a
     * second and leaves no frontier, so the user never walks up to its signs; the camera has to look.
     */
    val frontiersFromCamera: Boolean = false,
    /**
     * Depth samples that jump by more than this fraction of their range (and at least 5 cm) from
     * a neighbouring pixel are dropped as "flying pixels".
     *
     * At a depth edge - a door jamb against the room behind it - depth sensors return values
     * smeared between the two surfaces. Kept, they land in the gap and thicken every edge by a
     * cell or two, which is enough to close a doorway. Dropping them loses nothing real: the
     * surfaces either side are still seen by their other pixels.
     */
    val depthEdgeRejectFraction: Float = 0.06f,
    /**
     * Radius of the user's body footprint, marked FREE on every tracked frame.
     *
     * Free space otherwise only comes from floor the sensor actually sees, and the floor under a
     * person holding a phone upright is never in view. They are standing on it, though, which is
     * better evidence than any depth return. Cells already OCCUPIED are left alone, so a wall
     * beside the user is never walked out of the map.
     */
    val footprintFreeRadiusMeters: Float = 0.25f,
    /**
     * How far behind the phone the body's centre is: people hold the phone out in front.
     *
     * The footprint is centred there, never on the phone. Centred on the phone it reached ~0.5 m
     * AHEAD of where the person stands, marked the edge of a stairwell as floor, and walked a
     * simulated user into it.
     */
    val footprintBehindPhoneMeters: Float = 0.3f,

    // ---------------------------------------------------------------- floor + obstacle extraction
    /** Points below this height above the floor count as floor, not obstacle. */
    val minObstacleHeightMeters: Float = 0.10f,
    /**
     * How far below the floor estimate a point may sit and still be believed.
     *
     * Anything lower is not evidence of free space - it is evidence that the floor estimate is
     * too high, usually because a desk or table was mistaken for the floor. Treating those points
     * as "floor, therefore walkable" is how a map fills with green that bleeds through walls and
     * over obstacles. Discarding them fails safe: less claimed free space, not more.
     */
    val floorBandBelowMeters: Float = 0.12f,
    /** Points above this height above the floor count as ceiling / overhead, not obstacle. */
    val maxObstacleHeightMeters: Float = 2.10f,
    /**
     * A return this far BELOW the floor means the floor is missing where its ray crossed floor
     * level: a stairwell, a step down, a platform edge. That crossing is marked as an obstacle.
     *
     * Such returns used to be discarded, so a stairwell was merely unknown - and anything that
     * treated unknown floor as walkable (the footprint did, once) walked straight into it. If the
     * floor estimate itself is wrong the same rule produces phantom obstacles, never phantom
     * floor: it fails safe.
     */
    val dropOffDepthMeters: Float = 0.2f,
    /** A drop-off is marked this much further towards the observer than its edge (see integrateDepth). */
    val dropMarginMeters: Float = 0.3f,
    /**
     * Walking straight on needs the floor ahead to have been seen by depth from within this range:
     * beyond it noise (8 mm x range squared) outgrows a 25 cm step down, and a descending escalator
     * seen only from far off looked like floor.
     */
    val nearFloorVerifyMeters: Float = 3.5f,
    /**
     * The floor within about this distance in front of the phone is below the camera's view even
     * when it is tilted down. Unknown cells there are bridged as floor, but ONLY when seen floor
     * continues directly beyond them - so an unseen edge is never bridged. See NavigationEngine.
     */
    val blindZoneMeters: Float = 0.5f,
    /**
     * Bridge the gap beyond already-free floor in front (the footprint), not only from the phone.
     * Needed by a camera that cannot be tilted at the floor; see NavigationEngine.bridgeBlindZone.
     */
    val blindZoneSkipsFootprint: Boolean = false,
    /** Floor estimation histogram bin size. */
    val floorHistogramBinMeters: Float = 0.05f,
    /** Minimum points in the winning bin before a floor estimate is trusted at all. */
    val floorMinSupportPoints: Int = 60,
    /** Floor estimate confidence must reach this before ANY point is classified as an obstacle. */
    val floorMinConfidence: Float = 0.45f,
    /** Temporal smoothing factor for the floor height estimate. */
    val floorSmoothingAlpha: Float = 0.25f,
    /**
     * A held phone sits between these heights above the floor. Depth-based floor candidates
     * outside the band are rejected, which is what keeps a desk at 0.75 m from being taken for
     * the floor when the phone is at 1.3 m.
     */
    val floorMinDropMeters: Float = 0.7f,
    val floorMaxDropMeters: Float = 2.6f,
    /**
     * Once the floor is established, a candidate this much HIGHER than the current estimate is
     * ignored unless it persists for [floorRiseConfirmMillis]. Floors do not jump up by a table
     * height; the usual cause is the camera seeing only a table. A sustained rise (a ramp, a
     * raised landing) is still accepted.
     */
    val floorMaxRiseMeters: Float = 0.25f,
    val floorRiseConfirmMillis: Long = 2000,

    // ---------------------------------------------------------------- obstacle inflation
    /**
     * The user is not a point. Obstacles are inflated by this radius before planning, and nothing
     * inside it is ever walked into: this is the HARD envelope - a body radius (~0.25 m) plus a
     * small margin.
     *
     * Keeping paths away from walls is [clearanceCostRadiusMeters]' job, not this one's. At 0.45 m
     * the envelope alone needed ~1 m of clear width once depth noise thickened the walls: a 2 m
     * corridor left a 0.7 m band, the forward check fired "obstacle ahead" whenever the user drifted
     * 20 cm off centre, and a standard doorway (0.81-0.91 m clear) could never be routed through.
     */
    val inflationRadiusMeters: Float = 0.30f,
    /** Cells within this distance of an obstacle get an extra planning cost (but stay passable). */
    val clearanceCostRadiusMeters: Float = 0.85f,
    /** Weight of the obstacle-proximity penalty in A* cost. */
    val clearanceCostWeight: Float = 2.2f,

    // ---------------------------------------------------------------- planning
    /** Extra A* cost applied when the path changes direction: discourages zig-zag. */
    val turnPenalty: Float = 0.35f,
    /** Hard cap on A* expansions so planning can never stall a frame budget. */
    val maxAStarExpansions: Int = 40_000,
    /**
     * Unknown space is NOT free. Local planning refuses unknown cells entirely, except within
     * this many cells of the goal, so an exploration goal sitting on a frontier stays reachable.
     */
    val allowUnknownNearGoalCells: Int = 3,

    // ---------------------------------------------------------------- frontier exploration
    /** Frontier clusters smaller than this are noise and are rejected. */
    val minFrontierCells: Int = 6,
    /**
     * Frontier clusters longer than this are split into pieces no longer than it, each with its
     * own waypoint. In open space the edge of what has been scanned is one long arc that passes the
     * user; judged as one cluster its waypoint lands at the user's feet ("already reached"), and
     * nothing was ever selected.
     */
    val frontierSegmentMeters: Float = 3.0f,
    /** Radius (in cells) used to estimate how much unknown space a frontier would reveal. */
    val informationGainRadiusCells: Int = 12,
    /** Frontier score weights. Not scientifically derived: tune on real hardware. */
    val weightSemantic: Float = 3.0f,
    val weightInformation: Float = 1.5f,
    val weightDistance: Float = -1.0f,
    val weightRevisit: Float = -2.0f,
    val weightRisk: Float = -2.0f,
    /**
     * Bonus for frontiers along the long axis of the free space around the user: down a
     * concourse or corridor rather than off to its side, where shops and rooms open. Scaled by how
     * elongated that space is, so it does nothing in a square lobby. Off (0) until measured; see
     * exploration/SpaceShape.kt.
     */
    val weightAxis: Float = 0f,
    /** Free space within this radius of the user decides the long axis. */
    val axisRadiusMeters: Float = 8f,
    /**
     * Weight on how cluttered a frontier's surroundings are (shelving, tables, a room's
     * furniture); negative penalises, like the other penalty weights. Off (0) until measured.
     * Walls count too, so a narrow corridor scores some clutter as well.
     */
    val weightClutter: Float = 0f,
    /** Blocked cells within this radius of a frontier count as its clutter. */
    val clutterRadiusMeters: Float = 2f,
    /**
     * Once the user has mapped up to the chosen frontier, the frontier nearest it (within this
     * distance) is chosen next, unless another scores at least [frontierContinuationMargin] more.
     */
    val frontierContinuationMeters: Float = 3f,
    val frontierContinuationMargin: Float = 0.5f,
    /**
     * Weight of advice from outside the engine (see [com.navassist.navcore.semantic.AdviceDirection]):
     * comparable to a sign, below what a located destination does. No adviser, no effect.
     */
    val weightAdvice: Float = 2.0f,
    /** Advice fades to nothing this far either side of the suggested direction. */
    val adviceHalfAngleDegrees: Float = 60f,
    /** Advice older than this is ignored: the user has moved on from where it was given. */
    val adviceMaxAgeMillis: Long = 20_000,
    /**
     * New advice releases a committed frontier it does not point at, when it points at another.
     * Off by default: advice then reaches the engine only through the frontier score.
     */
    val adviceReleasesCommitment: Boolean = false,
    /**
     * Advice pointing where no frontier lies turns the user to look that way, once per answer.
     * Off by default for the same reason: with it on, advice steers.
     */
    val adviceTurnsToLook: Boolean = false,
    /**
     * Weight of the long-term planner's guesses (see [com.navassist.navcore.semantic.PlannerHypothesis]):
     * like advice, a nudge on frontier choice, never a path or a stop. No planner, no effect.
     */
    val weightPlanner: Float = 2.0f,
    /** A plan's guesses fade to 1/e of their confidence over this long, until the next plan. */
    val plannerFadeMillis: Long = 90_000,
    /** A frontier counts as reached within this distance. */
    val frontierReachedMeters: Float = 0.9f,
    /** Frontiers we failed to route to are blacklisted within this radius. */
    val frontierBlacklistRadiusMeters: Float = 0.8f,
    /**
     * A blacklisted area is given another chance after this long: the map around it has usually
     * changed (a doorway seen properly, a sensor dropout recovered), and a permanent blacklist
     * could erase the only way on.
     */
    val frontierBlacklistMillis: Long = 90_000,
    /**
     * The user's own position is only written off as exhausted once they have walked this far
     * since the session began. Before that, "nothing to explore" means the map is not ready yet.
     */
    val minTravelBeforeDeadEndMeters: Float = 2.0f,
    /** Consecutive planning failures before a frontier is abandoned. */
    val frontierFailuresBeforeBlacklist: Int = 3,
    /** Minimum spacing between failed attempts counted against an exploration waypoint. */
    val frontierFailureIntervalMillis: Long = 1000,
    /** Abandon a waypoint after this long without measurable approach, allowing time to turn. */
    val frontierNoProgressMillis: Long = 20_000,
    /** Approach needed to renew the exploration progress timeout. */
    val frontierProgressMeters: Float = 0.3f,
    /**
     * A committed exploration waypoint is released once no frontier cell (FREE next to UNKNOWN)
     * remains within this distance of it: whatever it was chosen to reveal has been seen, even
     * from afar.
     */
    val frontierCommitUnknownRadiusMeters: Float = 1.0f,

    // ---------------------------------------------------------------- topological memory
    /** A new graph node is created once the user has travelled this far from the last one. */
    val topoNodeSpacingMeters: Float = 2.5f,
    /** A new node closer than this to an existing one is merged into it (revisit detection). */
    val topoMergeRadiusMeters: Float = 1.6f,
    /** Heading change (radians) that justifies dropping a node even before the spacing is met. */
    val topoTurnThresholdRadians: Float = 0.9f,
    /**
     * How long the route to a located target may keep failing before the sighting is abandoned
     * and exploration resumes.
     *
     * Time-based rather than a frame count on purpose: a failed plan clears the current path, so
     * the engine replans on EVERY subsequent frame. A "give up after N failures" rule would
     * therefore fire in a few hundred milliseconds at 30 fps - long before a user has finished
     * turning around.
     */
    val targetRouteAbandonMillis: Long = 4000,

    // ---------------------------------------------------------------- navigation control
    /** Waypoint lookahead distance: we steer towards a point this far along the path. */
    val lookaheadMeters: Float = 1.5f,
    val minLookaheadMeters: Float = 0.8f,
    /** |heading error| below this is STRAIGHT. */
    val straightThresholdDegrees: Float = 15f,
    /** Once turning, we keep turning until the error drops below this (hysteresis). */
    val turnReleaseDegrees: Float = 8f,
    /** |heading error| above this means the user is badly misaligned: stop and turn in place. */
    val sharpTurnDegrees: Float = 65f,
    /** Exponential smoothing on the heading error: single-frame estimates are noisy. */
    val headingSmoothingAlpha: Float = 0.35f,
    /**
     * A command must hold for this long before it is emitted.
     *
     * Time, not frames. The engine is driven by the AR render loop, so a frame count means
     * whatever the device's frame rate happens to be - three frames is 300 ms at 10 fps but
     * 100 ms at 30 fps, and at 100 ms the guidance can legally change ten times a second, which
     * is exactly what "left, no right, no left" sounds like.
     */
    val commandStabilityMillis: Long = 350,
    /**
     * Once a turn is announced, hold it for at least this long.
     *
     * A person needs a beat to hear an instruction and start turning. Re-deciding before they
     * have moved means the engine is reacting to a world the user has not acted on yet, and the
     * two of you oscillate. Safety stops ignore this and interrupt immediately.
     */
    val commandMinDwellMillis: Long = 1400,
    /**
     * How far ahead a turn is ended: the time between "straight" being said and the person
     * actually stopping their turn.
     *
     * Someone turning at 60 degrees a second keeps turning for their whole reaction time after
     * hearing "straight". Waiting until they face the path means they always overshoot it by that
     * much, the engine corrects the other way, and the two oscillate. The controller measures the
     * user's actual turn rate and says "straight" this long before they would reach the path.
     */
    val turnLeadMillis: Long = 500,
    /**
     * Ending a turn needs this much consistent evidence - far less than [commandStabilityMillis],
     * because a turn held too long is an overshoot, but enough that one jittery frame cannot
     * interrupt a turn the user is in the middle of.
     */
    val turnEndStabilityMillis: Long = 150,
    /**
     * When going straight would clip an obstacle's safety envelope but the path bends away from
     * it by at least this much, the user is steered back onto the path instead of stopped.
     */
    val driftCorrectionDegrees: Float = 3f,
    /**
     * The forward gate stops for obstacles only up to the steering waypoint, not the full sweep: a
     * map that knows the walls around a corner (a 360-degree LiDAR) otherwise stops the user in
     * front of the corner the path turns at.
     */
    val forwardGateToWaypoint: Boolean = false,
    /**
     * Leaving an inflation halo, a cell at least this far from any obstacle may be crossed: the body
     * fits (radius 0.25 m) and the halo is only a comfort margin. Closer cells must increase clearance.
     */
    val haloEscapeMinClearanceMeters: Float = 0.3f,
    /** A* may cross halo cells near the start only when the start itself is inside a halo. */
    val haloEscapeOnlyFromHalo: Boolean = false,

    // ---------------------------------------------------------------- long-term planning (strategy/)
    /** The long-term planner is consulted at least this often while a subgoal runs or none does. */
    val plannerReplanMillis: Long = 10_000,
    /**
     * Arrival only once the destination's label has been read at its door (the VERIFY_DESTINATION
     * skill), never on proximity to an earlier sighting.
     */
    val arrivalRequiresVerification: Boolean = false,
    /**
     * A reading of the destination counts as verifying it when taken from within this of where it is
     * believed to be: close enough that the right door is the one being read.
     */
    val verifyRangeMeters: Float = 5f,
    /** As [verifyRangeMeters], for a named place (a shop), whose name is high on its fascia. */
    val verifyRangeNamedPlaceMeters: Float = 10f,
    /** Distance at which the final target counts as reached. */
    val arrivalRadiusMeters: Float = 1.0f,
    /**
     * When a located destination is not itself reachable (a sign over glass, a plate on a wall,
     * unscanned floor), the engine heads for the nearest reachable spot within this distance of it
     * and counts arrival there.
     */
    val targetApproachRadiusMeters: Float = 1.5f,
    /** Time spent continuously within [arrivalRadiusMeters] before ARRIVED is declared. */
    val arrivalStableMillis: Long = 600,
    /**
     * Immediate-path safety check: if any inflated-blocked or unknown cell lies within this
     * distance straight ahead, STRAIGHT is suppressed in favour of STOP.
     */
    val forwardSafetyDistanceMeters: Float = 0.9f,

    // ---------------------------------------------------------------- state machine / safety
    /** Radius around the user over which map confidence is measured. */
    val mapConfidenceRadiusMeters: Float = 3.0f,
    /** Fraction of the cells within that radius that must be known before we start moving. */
    val minMapConfidenceToNavigate: Float = 0.18f,
    /**
     * Minimum time spent actively scanning before the first movement instruction.
     *
     * Map confidence alone clears its threshold within a second of pointing down a corridor, and
     * a map that thin produces a confident-sounding "left" based on almost nothing. The user has
     * no way to know the difference between a considered instruction and a guess, so the engine
     * owes them a deliberate look around first.
     *
     * This counts time with tracking AND depth actually available, not wall-clock since start, so
     * a slow ARCore warm-up or a few seconds of lost tracking does not eat the budget.
     */
    val minScanMillis: Long = 10_000,
    /**
     * Before that scan finishes, the user turns on the spot through this many degrees, so the map
     * starts with every way out rather than only the view ahead. 0 = no turn. Off by default: on
     * the benchmark it found destinations behind the start, but cost more elsewhere (90.5% -> 87.2%
     * with the oracle over 20 seeds) - the extra ways out it maps compete with the one ahead.
     */
    val initialLookAroundDegrees: Float = 0f,
    /** The turn may hold the scan past [minScanMillis] by at most this long. */
    val initialLookAroundMaxExtraMillis: Long = 8_000,
    /**
     * Scan time is credited while the latest depth image is at most this old.
     *
     * Depth usually updates more slowly than the camera, and the adapter drops frames that would
     * only repeat the previous depth image, so crediting only frames that carry depth would make
     * the scan last several times longer than [minScanMillis].
     */
    val scanDepthFreshMillis: Long = 300,
    /** No depth for longer than this and the engine stops and asks the user to SCAN. */
    val depthStarvationMillis: Long = 1500,
    /** Tracking must be good for this long before leaving LOST_TRACKING. */
    val trackingRecoveryMillis: Long = 600,
    /** Tracking confidence below this counts as lost. */
    val minTrackingConfidence: Float = 0.3f,

    // ---------------------------------------------------------------- semantics
    /** Semantic observations older than this are ignored. */
    val semanticMaxAgeMillis: Long = 30_000,
    /** Directional hints (e.g. "rooms 300-349 to the right") apply within this half-angle. */
    val semanticDirectionHalfAngleDegrees: Float = 55f,
    /** Observations below this confidence are discarded on arrival. */
    val semanticMinConfidence: Float = 0.3f,
    /**
     * Typical mounting height of the signs worth ranging without depth: a shop's name on the fascia
     * over its entrance, a hanging sign. Real ones sit at about 3-5 m; the estimate's range error
     * is proportional to how far off this is (0.5 m off at a 2.7 m rise is about 18%).
     */
    val heightRangingMountMeters: Float = 4.0f,
    /** Readings flatter than this are not ranged: near horizontal, the range blows up. */
    val heightRangingMinElevationDegrees: Float = 12f,
    /** Nearer than this, depth should have placed it; farther, the estimate is too loose. */
    val heightRangingMinRangeMeters: Float = 3.5f,
    val heightRangingMaxRangeMeters: Float = 15f,
    /**
     * A facility's sign (a washroom's) placed higher than this above the floor hangs over the way
     * to it rather than marking it: a hint, never the destination. Door signs sit at about 1.6 m,
     * hanging ones at 2.5 m and up.
     */
    val facilitySignMaxHeightMeters: Float = 2.3f,
    /**
     * A destination plate read without depth is guessed this far along its bearing, and followed
     * up (see SemanticHintStore.glimpse): for at most [glimpseMaxAgeMillis], until the user is
     * within [glimpseReachedMeters] of the guess. A spent guess blocks new ones within
     * [glimpseSpentRadiusMeters] for [glimpseMemoryMillis].
     */
    val glimpseRangeMeters: Float = 2.5f,
    val glimpseMaxAgeMillis: Long = 15_000,
    val glimpseReachedMeters: Float = 1.0f,

    // ---------------------------------------------------------------- arrival (see DoorInspector)
    /**
     * Near a glimpse, turn to face it and look, for up to [doorLookMillis], before spending it. A
     * reading made while facing it is placed where the LiDAR met the wall on its bearing, once two
     * agree. Off by default.
     */
    val inspectsDoors: Boolean = false,
    /** Start facing a glimpse from this close. */
    val glimpseFaceMeters: Float = 1.8f,
    val doorLookMillis: Long = 6_000,
    val doorLookToleranceDegrees: Float = 12f,
    /**
     * With [inspectsDoors]: also stop to look at a door never read, when the numbering puts the
     * destination within this of the user, at [expectedDoorMinConfidence] or better. 0 = never.
     */
    val expectedDoorLookMeters: Float = 0f,
    val expectedDoorMinConfidence: Float = 0.5f,
    /** A door looked at and not read is left alone, within this radius, for this long. */
    val expectedDoorSpentRadiusMeters: Float = 2f,
    val expectedDoorMemoryMillis: Long = 90_000,

    // ---------------------------------------------------------------- address belief (see AddressBelief)
    /**
     * Keep what the camera has looked at, steer exploration by the long-term planner's belief when it has
     * one, and stop at the door that belief points to. Off by default.
     */
    val beliefSteers: Boolean = false,
    /** With [beliefSteers]: a place must hold this much of the belief to be worth stopping at. */
    val beliefDoorMinWeight: Float = 0.35f,
    /**
     * A lift asked for a floor either goes there or stays: a display showing another floor names the one
     * the user never left, so the map and everything read on it are kept. Off by default.
     */
    val liftStaysOrArrives: Boolean = false,

    /**
     * A subgoal beyond the local map is reached over the walked graph, not aimed at through whatever wall
     * lies between; and one the user has stood still on for a while is given up as blocked, so that
     * something else can move them. Off by default.
     */
    val subgoalsRecover: Boolean = false,

    val glimpseSpentRadiusMeters: Float = 1.5f,
    val glimpseMemoryMillis: Long = 60_000,
    /**
     * Room numbers: fit how they run along the corridor from every nearby plate read
     * (see RoomNumberModel) and steer towards where the target's should be. Off falls back to
     * comparing the first and last plate seen. With fewer than three plates, the fallback is used
     * either way.
     */
    val roomNumberModel: Boolean = true,
    /** Most the numbering estimate adds to a frontier's semantic score, at full confidence. */
    val roomNumberModelMaxScore: Float = 0.8f,

    // ---------------------------------------------------------------- phone aim (see AimPolicy)
    /** Looking for a shop: hold the camera this far above horizontal; null = the usual hold. */
    val namedPlaceAimPitchDegrees: Float? = 10f,
    /** Looking for a numbered room: sweep the phone this far either side while walking; 0 = never. */
    val roomSearchSweepDegrees: Float = 0f,

    // ---------------------------------------------------------------- output throttling
    /** Minimum interval between snapshots pushed to JS, unless status/command changed. */
    val snapshotIntervalMillis: Long = 120,
) {
    /** Number of cells along one edge of the local grid. */
    val gridCells: Int get() = (gridSizeMeters / gridResolutionMeters).toInt()

    val inflationRadiusCells: Int
        get() = kotlin.math.ceil(inflationRadiusMeters / gridResolutionMeters).toInt()

    val clearanceCostRadiusCells: Int
        get() = kotlin.math.ceil(clearanceCostRadiusMeters / gridResolutionMeters).toInt()
}
