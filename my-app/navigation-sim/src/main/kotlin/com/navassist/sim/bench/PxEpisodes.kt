package com.navassist.sim.bench

import com.navassist.navcore.semantic.NavigationTarget
import com.navassist.sim.sensor.BodyPose
import com.navassist.sim.world.MultiFloorBuilding
import com.navassist.sim.world.MultiFloorFamily
import com.navassist.sim.world.NumberingFamily
import com.navassist.sim.world.ProceduralFloor
import com.navassist.sim.world.SignPolicy
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.random.Random

/**
 * Trips for the ProjectX comparison (projectx/README.md), run only when a filter starts with "px".
 *
 * "px-dev" is for development: the numbering families already in the repo, in buildings no earlier
 * experiment used. Every family is in it on purpose. All of them have been looked at while designs
 * were being made, so none can serve as a test any more; the test buildings are kept elsewhere.
 */
object PxEpisodes {

    /** Seeds start far from the ones in [Benchmark.procedural] (1-6) and [Benchmark.multiFloor] (101-104). */
    private const val DEV_SEED = 1000L
    private const val DEV_FLOORS_PER_FAMILY = 10
    private const val DEV_BUILDINGS_PER_FAMILY = 8
    private const val TRIPS = 2

    /** A trip worth taking starts at least this far from the destination's plate. */
    private const val MIN_START_METERS = 15f

    private val E = (PI / 2).toFloat()
    private val W = (-PI / 2).toFloat()

    val all: List<Episode> by lazy { devSingleFloor() + devMultiFloor() }

    fun select(filter: String): List<Episode> = all.filter { filter in it.id }

    /** Accurate signs in six buildings of ten, none in two, misleading ones in two, as in [Benchmark.procedural]. */
    private fun signPolicy(r: Random) = when (r.nextInt(10)) {
        in 0..5 -> SignPolicy.ACCURATE
        in 6..7 -> SignPolicy.MISSING
        else -> SignPolicy.MISLEADING
    }

    private fun startPoint(r: Random, floor: ProceduralFloor, awayFrom: ProceduralFloor.Room?): BodyPose {
        var start = floor.corridorPoint(0.1f + 0.8f * r.nextFloat())
        if (awayFrom != null) {
            var tries = 0
            while (hypot(start.first - awayFrom.plateX, start.second - awayFrom.plateY) < MIN_START_METERS && tries++ < 50) {
                start = floor.corridorPoint(0.1f + 0.8f * r.nextFloat())
            }
        }
        return BodyPose(start.first, start.second, if (r.nextBoolean()) E else W)
    }

    /** Rooms with a plain number: a lettered suite (213A) is never the destination. */
    private fun destinations(floor: ProceduralFloor) = floor.rooms.filter { it.label.last().isDigit() }

    private fun devSingleFloor(): List<Episode> = NumberingFamily.entries.flatMap { family ->
        (1..DEV_FLOORS_PER_FAMILY).flatMap { b ->
            val seed = DEV_SEED + b
            val r = Random(seed * 7919L + family.ordinal)
            val floor = ProceduralFloor(family, seed, signPolicy(r))
            destinations(floor).shuffled(r).take(TRIPS).mapIndexed { t, room ->
                Episode(
                    "px-dev-sf-${floor.name}-${t + 1}-${room.label}", "px-dev-sf-${family.name.lowercase()}",
                    { floor.build() }, startPoint(r, floor, room), NavigationTarget.Room(room.label),
                    truth = NumberingTruth(family, floor.risingEast, floor.oddNorth, 0f..ProceduralFloor.CORRIDOR),
                    buildingId = "px-dev-sf-${floor.name}",
                )
            }
        }
    }

    private fun devMultiFloor(): List<Episode> = MultiFloorFamily.entries.flatMap { family ->
        (1..DEV_BUILDINGS_PER_FAMILY).flatMap { b ->
            val seed = DEV_SEED + b
            val r = Random(seed * 104729L + family.ordinal)
            val building = MultiFloorBuilding(family, seed, floors = 3 + r.nextInt(2), signPolicy = signPolicy(r))
            // Where the digit names the wing, every floor repeats the numbers: the room is on this one.
            val sameFloor = family == MultiFloorFamily.DIGIT_IS_WING
            (1..TRIPS).map { t ->
                val startFloor = r.nextInt(building.floors)
                val goalFloor = if (sameFloor) startFloor else (startFloor + 1 + r.nextInt(building.floors - 1)) % building.floors
                val room = destinations(building.plans[goalFloor]).filter { !sameFloor || it.inWing }.random(r)
                Episode(
                    "px-dev-mf-${building.name}-$t-f${startFloor + 1}-${room.label}", "px-dev-mf-${family.name.lowercase()}",
                    { building.scene(startFloor) },
                    startPoint(r, building.plans[startFloor], room.takeIf { goalFloor == startFloor }),
                    NavigationTarget.Room(room.label),
                    multiFloor = building, startFloor = startFloor, goalFloor = goalFloor,
                    buildingId = "px-dev-mf-${building.name}",
                )
            }
        }
    }
}
