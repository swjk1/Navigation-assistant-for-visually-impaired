package com.navassist.sim.bench

import com.navassist.navcore.geometry.Vec2
import com.navassist.navcore.semantic.NavigationTarget
import com.navassist.navcore.semantic.RoomNumberModel
import com.navassist.navcore.semantic.SemanticObservation
import com.navassist.navcore.strategy.GoalBelief
import com.navassist.navcore.strategy.GoalBeliefSource
import com.navassist.navcore.strategy.LongTermPlanner
import com.navassist.navcore.strategy.PlannerContext
import com.navassist.navcore.strategy.StrategicSubgoal
import com.navassist.navcore.strategy.WeightedPlace
import com.navassist.navcore.world.LandmarkKind
import com.navassist.sim.SimSettings
import com.navassist.sim.Simulation
import com.navassist.sim.foxglove.arr
import com.navassist.sim.foxglove.json
import com.navassist.sim.foxglove.obj
import com.navassist.sim.world.Scene
import java.io.File
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max

/**
 * Direct belief evaluation on shared B1 trajectories (TASK-3-evaluation.md section 3.2).
 *
 * B1 drives the robot while any number of [GoalBeliefSource] observers watch the exact same
 * [PlannerContext] stream through [ShadowPlanner] (which always returns null, leaving B1's run
 * bit-for-bit unchanged). At every plate reading and every 10 m walked, each observer's belief is
 * projected onto a shared 5 m cell grid per floor plus one "elsewhere" cell, and scored by log
 * probability (floored at 0.001) and midrank of the cell holding the true destination door.
 */
object BeliefScoring {

    const val CELL_SIZE_METERS = 5.0f
    const val PROBABILITY_FLOOR = 0.001
    const val DISTANCE_SAMPLE_METERS = 10.0f

    /** One 5 m plan-coordinate cell on one floor. */
    data class Cell(val floor: Int, val gx: Int, val gy: Int)

    /** The shared 5 m cell grid of a building (plus one "elsewhere" bin) and its true goal cells. */
    class Grid(
        val cells: List<Cell>,
        val goalCells: Set<Cell>,
    ) {
        val totalBins: Int = cells.size + 1
        private val indexOf: Map<Cell, Int> = cells.withIndex().associate { (i, c) -> c to i }
        private val elsewhereIndex: Int = cells.size
        private val goalIndices: List<Int> = goalCells.map { indexOf.getValue(it) }

        /**
         * Spreads [belief] over the building's 5 m cells plus one "elsewhere" cell and scores the
         * true goal cell. Null belief is treated as uniform over all bins.
         */
        fun score(
            belief: GoalBelief?,
            currentFloor: Int,
            currentFloorLabel: String,
            liftLabels: List<String>?,
            canonicalToPlan: (Vec2) -> Pair<Float, Float>?,
        ): Score {
            val probs = DoubleArray(totalBins)
            if (belief == null) {
                val u = 1.0 / totalBins
                probs.fill(u)
            } else {
                for (place in belief.places) {
                    val floorIdx = resolveFloor(place.floor, currentFloor, currentFloorLabel, liftLabels)
                    val plan = if (floorIdx >= 0) canonicalToPlan(place.position) else null
                    val idx = if (plan != null) indexOf[cellOf(floorIdx, plan.first, plan.second)] else null
                    probs[idx ?: elsewhereIndex] += place.weight.toDouble()
                }
                val spread = belief.elsewhere.toDouble() / totalBins
                for (i in probs.indices) probs[i] += spread
            }
            val trueProb = goalIndices.sumOf { probs[it] }
            val floored = max(trueProb, PROBABILITY_FLOOR)
            val logScore = ln(floored)
            val bestGoalProb = goalIndices.maxOf { probs[it] }
            var higher = 0
            var equal = 0
            for (p in probs) {
                when {
                    p > bestGoalProb + 1e-12 -> higher++
                    abs(p - bestGoalProb) <= 1e-12 -> equal++
                }
            }
            val rank = higher + (equal + 1.0) / 2.0
            val normRank = if (totalBins > 1) (rank - 1.0) / (totalBins - 1.0) else 0.0
            return Score(
                trueProbability = trueProb,
                flooredProbability = floored,
                logScore = logScore,
                rank = rank,
                normalizedRank = normRank,
                totalCells = totalBins,
                elsewhereMass = probs[elsewhereIndex],
            )
        }

        private fun resolveFloor(
            label: String?,
            currentFloor: Int,
            currentFloorLabel: String,
            liftLabels: List<String>?,
        ): Int {
            if (label == null) return currentFloor
            if (liftLabels != null) {
                return liftLabels.indexOfFirst { it.equals(label, ignoreCase = true) }
            }
            return if (label.equals(currentFloorLabel, ignoreCase = true)) currentFloor else -1
        }

        companion object {
            fun cellOf(floor: Int, x: Float, y: Float): Cell =
                Cell(floor, floor(x / CELL_SIZE_METERS).toInt(), floor(y / CELL_SIZE_METERS).toInt())

            fun fromPrepared(prepared: Benchmark.Prepared): Grid {
                val ep = prepared.episode
                val building = ep.multiFloor
                val floorCount = building?.floorCount ?: 1
                val cellSet = LinkedHashSet<Cell>()
                for (f in 0 until floorCount) {
                    val scene = building?.scene(f) ?: ep.scene()
                    addFloorCells(cellSet, f, scene)
                }
                val goalCells = LinkedHashSet<Cell>()
                for ((gx, gy) in prepared.goals) {
                    val c = cellOf(ep.goalFloor, gx, gy)
                    cellSet += c
                    goalCells += c
                }
                return Grid(cellSet.toList(), goalCells)
            }

            private fun addFloorCells(out: MutableSet<Cell>, floor: Int, scene: Scene) {
                for (slab in scene.floors) {
                    if (abs(slab.maxY) >= 0.05f) continue
                    val minX = slab.minX
                    val maxX = slab.maxX
                    val minY = -slab.maxZ
                    val maxY = -slab.minZ
                    val gx0 = floor(minX / CELL_SIZE_METERS).toInt()
                    val gx1 = ceil(maxX / CELL_SIZE_METERS).toInt() - 1
                    val gy0 = floor(minY / CELL_SIZE_METERS).toInt()
                    val gy1 = ceil(maxY / CELL_SIZE_METERS).toInt() - 1
                    for (gy in gy0..max(gy0, gy1)) {
                        for (gx in gx0..max(gx0, gx1)) {
                            out += Cell(floor, gx, gy)
                        }
                    }
                }
            }
        }
    }

    /** Score of one belief snapshot on the shared 5 m cell grid. */
    data class Score(
        val trueProbability: Double,
        val flooredProbability: Double,
        val logScore: Double,
        /** Midrank of the true goal cell (1 = highest probability; (totalCells+1)/2 = uniform tie). */
        val rank: Double,
        /** (rank - 1) / (totalCells - 1): 0 = best, 0.5 = uniform, 1 = worst. */
        val normalizedRank: Double,
        val totalCells: Int,
        val elsewhereMass: Double,
    )

    /** One sampling event along a trip, with every observer's belief score at that instant. */
    data class Sample(
        val trigger: String,
        val seconds: Double,
        val walkedMeters: Float,
        val floor: Int,
        val scores: Map<String, Score>,
    )

    /** All belief samples recorded on one trip, plus the underlying B1 [RunRecord]. */
    data class EpisodeTrace(
        val episode: String,
        val building: String,
        val buildingId: String,
        val seed: Long,
        val totalCells: Int,
        val runRecord: RunRecord,
        val samples: List<Sample>,
    )

    /** Reference point 1: uniform belief over the building. */
    object UniformBeliefSource : GoalBeliefSource {
        override fun goalBelief(context: PlannerContext): GoalBelief = GoalBelief(emptyList(), 1.0f)
    }

    /**
     * Reference point 2: [RoomNumberModel]'s local numbering estimate built solely from the room
     * plates in [PlannerContext.snapshot.landmarks] (no ground truth, no side effects).
     */
    object RoomNumberBeliefSource : GoalBeliefSource {
        override fun goalBelief(context: PlannerContext): GoalBelief? {
            val targetNumber = (context.snapshot.goal as? NavigationTarget.Room)?.number ?: return null
            val model = RoomNumberModel()
            for (lm in context.snapshot.landmarks) {
                if (lm.kind != LandmarkKind.PLATE) continue
                val label = lm.label ?: continue
                val num = label.filter(Char::isDigit).toIntOrNull() ?: continue
                model.add(num, lm.position)
            }
            val estimate = model.estimate(targetNumber) ?: return null
            val c = estimate.confidence.coerceIn(0f, 1f)
            return GoalBelief(
                places = listOf(WeightedPlace(estimate.position, floor = null, weight = c)),
                elsewhere = 1f - c,
            )
        }
    }

    /**
     * Wraps a set of named [GoalBeliefSource] observers as a [LongTermPlanner] that ALWAYS returns
     * null, so B1 drives identically while every observer receives the exact same [PlannerContext]
     * stream (and any observer that also implements [LongTermPlanner] updates its internal state
     * via `decide`, with its returned subgoal ignored).
     */
    class ShadowPlanner(
        val observers: Map<String, GoalBeliefSource>,
    ) : LongTermPlanner {

        var lastContext: PlannerContext? = null
            private set

        override fun reset() {
            lastContext = null
            for (obs in observers.values) {
                if (obs is LongTermPlanner) obs.reset()
            }
        }

        override fun decide(context: PlannerContext): StrategicSubgoal? {
            lastContext = context
            for (obs in observers.values) {
                if (obs is LongTermPlanner) obs.decide(context)
            }
            return null
        }

        /** Queries every observer's belief without mutating state. */
        fun beliefs(context: PlannerContext): Map<String, GoalBelief?> =
            observers.mapValues { (_, obs) -> obs.goalBelief(context) }
    }

    /** Default reference observers always available without any external method branch. */
    fun defaultObservers(): Map<String, () -> GoalBeliefSource> = linkedMapOf(
        "uniform" to { UniformBeliefSource },
        "rnm" to { RoomNumberBeliefSource },
    )

    /**
     * Runs one episode with B1 driving (`baseConfigure`, typically `Designs.named("robot-rig-chest-c1")`)
     * while all [observers] shadow the trip, sampling whenever a room plate is read and every
     * [DISTANCE_SAMPLE_METERS] walked.
     */
    fun runEpisode(
        prepared: Benchmark.Prepared,
        seed: Long,
        observers: Map<String, () -> GoalBeliefSource> = defaultObservers(),
        baseConfigure: (SimSettings) -> SimSettings = Designs.named("robot-rig-chest-c1"),
    ): EpisodeTrace {
        val grid = Grid.fromPrepared(prepared)
        val shadow = ShadowPlanner(observers.mapValues { (_, factory) -> factory() })
        val settings = baseConfigure(
            SimSettings(
                prepared.episode.scene(),
                prepared.episode.start,
                target = prepared.episode.target,
                maxSeconds = prepared.maxSeconds,
                seed = Benchmark.simulationSeed(prepared.episode.id, seed),
                building = prepared.episode.multiFloor,
                startFloor = prepared.episode.startFloor,
            ),
        ).copy(longTermPlanner = { shadow })

        val sim = Simulation(settings)
        val samples = ArrayList<Sample>()
        var lastWalkSample = 0f
        var pendingPlateSample = false

        var targetReadCorrectly = false
        sim.perception.onCapture = { capture ->
            if (!targetReadCorrectly && sim.floor == prepared.episode.goalFloor) {
                if (capture.sightings.any { s ->
                    s.fate == "seen" && !s.misread && !s.sign.hanging &&
                        s.sign.y > 0f && s.sign.y < sim.scene.ceilingHeight &&
                        Benchmark.names(s.sign, prepared.episode.target)
                }) {
                    targetReadCorrectly = true
                }
            }
        }

        sim.onPlaced = { _, placements ->
            if (placements.any { it.located.observation is SemanticObservation.Room }) {
                pendingPlateSample = true
            }
        }

        fun recordSample(trigger: String) {
            val ctx = buildContext(sim, shadow, trigger)
            val beliefs = shadow.beliefs(ctx)
            val liftLabels = prepared.episode.multiFloor?.liftLabels
            val scores = beliefs.mapValues { (_, b) ->
                grid.score(
                    belief = b,
                    currentFloor = sim.floor,
                    currentFloorLabel = sim.engine.world.floor ?: "",
                    liftLabels = liftLabels,
                    canonicalToPlan = { p -> sim.canonicalToPlan(p) },
                )
            }
            samples += Sample(
                trigger = trigger,
                seconds = sim.seconds,
                walkedMeters = sim.user.distanceWalked,
                floor = sim.floor,
                scores = scores,
            )
        }

        val hits = ArrayList<String>()
        var touching: Any? = null
        var located: Double? = null
        var closest = Float.MAX_VALUE
        val byState = LinkedHashMap<String, Double>()
        var lastSeconds = 0.0

        sim.listeners += { s, sample, _ ->
            if (s.floor == prepared.episode.goalFloor) {
                closest = minOf(closest, prepared.goals.minOf { (x, y) -> kotlin.math.hypot(sample.body.x - x, sample.body.y - y) })
            }
            val state = sample.status.name + (sample.stopReason?.let { "/${it.name}" } ?: "")
            byState[state] = (byState[state] ?: 0.0) + (sample.seconds - lastSeconds)
            lastSeconds = sample.seconds
            val box = s.user.touching
            if (box != null && box !== touching) hits += "${box.name} ${box.material}"
            touching = box
            if (located == null && sample.status == com.navassist.navcore.state.NavigationStatus.NAVIGATING) located = sample.seconds

            if (pendingPlateSample) {
                pendingPlateSample = false
                recordSample("plate_read")
            }
            if (s.user.distanceWalked - lastWalkSample >= DISTANCE_SAMPLE_METERS) {
                lastWalkSample = floor(s.user.distanceWalked / DISTANCE_SAMPLE_METERS) * DISTANCE_SAMPLE_METERS
                recordSample("walk_10m")
            }
        }

        val result = sim.run()
        val miss = prepared.goals.minOf { (x, y) -> kotlin.math.hypot(result.finalBody.x - x, result.finalBody.y - y) }
        val arrived = result.outcome == com.navassist.sim.Outcome.ARRIVED
        val onGoalFloor = result.finalFloor == prepared.episode.goalFloor
        val success = arrived && miss <= Benchmark.SUCCESS_RADIUS && onGoalFloor
        val verifiedSuccess = success && targetReadCorrectly
        val success1m = arrived && miss <= Benchmark.SUCCESS_RADIUS_1M && onGoalFloor
        val verifiedSuccess1m = success1m && targetReadCorrectly

        val record = RunRecord(
            episode = prepared.episode.id,
            seed = seed,
            success = success,
            arrived = arrived,
            falseArrival = arrived && !success,
            fell = result.outcome == com.navassist.sim.Outcome.FELL,
            collisions = result.collisions,
            seconds = result.seconds,
            walked = result.distanceWalked,
            shortest = prepared.shortest,
            spl = if (success) prepared.shortest / max(result.distanceWalked, prepared.shortest) else 0f,
            finalStatus = result.finalStatus.name,
            hits = hits,
            locatedSeconds = located,
            closestMeters = closest.takeIf { it < Float.MAX_VALUE },
            secondsByState = byState,
            changesPerMinute = result.instructionChangesPerMinute,
            minClearanceMeters = result.minClearanceMeters.takeIf { it < Float.MAX_VALUE },
            verifiedSuccess = verifiedSuccess,
            verifiedSpl = if (verifiedSuccess) prepared.shortest / max(result.distanceWalked, prepared.shortest) else 0f,
            targetReadCorrectly = targetReadCorrectly,
            success1m = success1m,
            verifiedSuccess1m = verifiedSuccess1m,
            finalDistanceMeters = if (onGoalFloor) miss else null,
        )

        return EpisodeTrace(
            episode = prepared.episode.id,
            building = prepared.episode.building,
            buildingId = prepared.episode.buildingId ?: Benchmark.buildingOf(prepared.episode.id),
            seed = seed,
            totalCells = grid.totalBins,
            runRecord = record,
            samples = samples,
        )
    }

    private fun buildContext(sim: Simulation, shadow: ShadowPlanner, trigger: String): PlannerContext {
        val e = sim.engine
        val snapshot = e.worldState()
        val prev = shadow.lastContext
        return PlannerContext(
            snapshot = snapshot,
            outcomes = e.executor.history.toList(),
            refuted = e.executor.refuted.toSet(),
            targetLandmarks = prev?.targetLandmarks.orEmpty(),
            trigger = trigger,
            active = e.executor.active,
            beliefs = e.beliefs,
            numberingTarget = prev?.numberingTarget,
            destinationVerified = prev?.destinationVerified ?: false,
        )
    }

    /** Writes belief scoring traces to JSON for analysis by `projectx/analysis/analyze.py`. */
    fun write(file: File, name: String, traces: List<EpisodeTrace>) {
        file.parentFile?.mkdirs()
        file.writeText(
            json {
                "name" to name
                "cellSizeMeters" to CELL_SIZE_METERS
                "probabilityFloor" to PROBABILITY_FLOOR
                "distanceSampleMeters" to DISTANCE_SAMPLE_METERS
                "traces" to arr {
                    for (t in traces) add(obj {
                        "episode" to t.episode
                        "building" to t.building
                        "buildingId" to t.buildingId
                        "seed" to t.seed
                        "totalCells" to t.totalCells
                        "samples" to arr {
                            for (s in t.samples) add(obj {
                                "trigger" to s.trigger
                                "seconds" to s.seconds
                                "walkedMeters" to s.walkedMeters
                                "floor" to s.floor
                                "scores" to obj {
                                    for ((method, sc) in s.scores) {
                                        method to obj {
                                            "trueProbability" to sc.trueProbability
                                            "flooredProbability" to sc.flooredProbability
                                            "logScore" to sc.logScore
                                            "rank" to sc.rank
                                            "normalizedRank" to sc.normalizedRank
                                            "totalCells" to sc.totalCells
                                            "elsewhereMass" to sc.elsewhereMass
                                        }
                                    }
                                }
                            })
                        }
                    })
                }
            } + "\n",
        )
    }
}
