package com.navassist.navcore.belief

import com.navassist.navcore.geometry.Vec2
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/** A room plate read this trip: its number, where it is, and the floor it was read on. */
data class ReadPlate(val number: Int, val position: Vec2, val floor: String?)

/** Everything the belief is computed from. All of it perceived, none of it ground truth. */
data class AddressEvidence(
    val target: Int,
    val plates: List<ReadPlate>,
    /** Doors on this floor whose plate was seen and never read. */
    val unreadDoors: List<Vec2>,
    /** Ways on from what has been mapped on this floor. */
    val frontiers: List<Vec2>,
    val looks: List<Look>,
    val here: Vec2,
    /** The floor being walked, as last read; null until it is. */
    val floor: String?,
    /** Lift buttons that turned out not to exist. */
    val missingFloors: Set<String> = emptySet(),
    /** The floor the trip began on, null while unnamed. */
    val startFloor: String? = null,
    /** Where a least-squares fit to the latest plates alone puts the destination (RoomNumberModel). */
    val fitted: Vec2? = null,
)

/**
 * Where the destination is, given what has been read AND what has been looked at without being read.
 *
 * The belief is joint over two things no plate says outright: how the building numbers its rooms, and
 * how the parts not yet seen are laid out. Each hypothesis is a pair (scheme s, layout m), weighted
 *
 *     w(s, m)  ~  P(s) P(m | map) * prod_j P(reading j | s, m) * prod_u (1 - d_u covers(u, s, m))
 *
 * and the destination's place is the mixture of where each pair puts it. In two levels:
 *
 *  - the BUILDING: what the leading digit means - the floor, with an offset between the lift's labels and
 *    the digits; the wing; or nothing. Evidence: digits read on each floor, and buttons that do not exist.
 *  - the FLOOR: runs of numbers along a wall, each proposed by a pair of plates and scored by all the
 *    others, times how far the corridor goes on beyond what was seen, which is summed over exactly.
 *
 * Deterministic: the same evidence always gives the same belief.
 */
class AddressBelief(
    private val reading: ReadingModel = ReadingModel(),
    /** False ignores looks that read nothing: the ablation of the look map. */
    private val usesLooks: Boolean = true,
) {

    /** Somewhere on this floor the plate may be. [normal] points out of its wall, when that is known. */
    data class Place(val position: Vec2, val normal: Vec2?, val weight: Float)

    /** What the leading digit means, with its posterior probability. */
    data class Digit(val kind: Kind, val liftOffset: Int, val probability: Float)
    enum class Kind { FLOOR, WING, NOTHING }

    data class Result(
        /** Places on this floor off the frontiers; their weights and the rest of these fields sum to 1. */
        val places: List<Place>,
        /** Beyond each frontier, in the order given. */
        val beyondFrontiers: List<Float>,
        /** On another floor, by the label its button should have. */
        val otherFloors: Map<String, Float>,
        val elsewhere: Float,
        val digits: List<Digit>,
        /** Of this floor's share before looking, how much no look has ruled out. */
        val unsearched: Float,
    ) {
        val thisFloor: Float get() = places.sumOf { it.weight.toDouble() }.toFloat() + beyondFrontiers.sum()
    }

    fun compute(e: AddressEvidence): Result {
        val digits = digitMeaning(e)
        var here = 0f
        var elsewhere = 0f
        val others = LinkedHashMap<String, Float>()
        for (d in digits) {
            when (d.kind) {
                Kind.FLOOR -> {
                    val label = labelOf(e.target / 100 + d.liftOffset)
                    val onThis = isWantedFloor(e, d.liftOffset)
                    here += d.probability * onThis
                    if (onThis < 1f) {
                        if (label == e.floor || label in e.missingFloors) elsewhere += d.probability * (1f - onThis)
                        else others.merge(label, d.probability * (1f - onThis), Float::plus)
                    }
                }
                // Where every floor repeats the numbers, the one asked from is the one meant.
                Kind.WING -> {
                    val start = if (e.floor == e.startFloor) STAY_ON_START else 1f - STAY_ON_START
                    here += d.probability * start
                    val back = e.startFloor
                    if (e.floor != back && back != null) others.merge(back, d.probability * (1f - start), Float::plus)
                    else elsewhere += d.probability * (1f - start)
                }
                Kind.NOTHING -> {
                    here += d.probability * 0.5f
                    elsewhere += d.probability * 0.5f
                }
            }
        }
        val floor = onThisFloor(e, digits)
        // Not found here, having looked: the share this floor keeps shrinks, the others' grow.
        val keep = here * floor.unsearched
        val total = keep + others.values.sum() + elsewhere
        if (total <= 0f) return Result(emptyList(), e.frontiers.map { 0f }, emptyMap(), 1f, digits, 0f)
        val scale = keep / total
        return Result(
            places = floor.places.map { it.copy(weight = it.weight * scale) },
            beyondFrontiers = floor.frontiers.map { it * scale },
            otherFloors = others.mapValues { it.value / total },
            elsewhere = elsewhere / total + scale * floor.nowhere,
            digits = digits,
            unsearched = floor.unsearched,
        )
    }

    // ------------------------------------------------------------------ the building

    /** The posterior over what the leading digit means, from the digits read on each floor. */
    fun digitMeaning(e: AddressEvidence): List<Digit> {
        if (e.target < 100) return listOf(Digit(Kind.NOTHING, 0, 1f))
        val byFloor = e.plates.filter { it.number >= 100 }.groupBy { it.floor }.mapValues { (_, plates) -> digitsOf(plates) }
        val right = 1f - reading.misreadRate
        val wrong = reading.misreadRate / 9f
        val out = ArrayList<Digit>()
        for ((offset, prior) in OFFSET_PRIOR) {
            var w = PRIOR_FLOOR * prior
            for ((label, digits) in byFloor) {
                val known = labelNumber(label)
                val expected = if (known != null) known - offset else digits.maxByOrNull { it.value }!!.key
                if (known == null) w *= UNNAMED_FLOOR_DIGIT
                for ((digit, count) in digits) repeat(min(count, MAX_VOTES)) { w *= if (digit == expected) right else wrong }
            }
            // The building has no such floor, so this cannot be how it names the destination's.
            if (labelOf(e.target / 100 + offset) in e.missingFloors) w *= MISSING_BUTTON
            out += Digit(Kind.FLOOR, offset, w)
        }
        var wing = PRIOR_WING
        var nothing = PRIOR_NOTHING
        for ((_, digits) in byFloor) for ((digit, count) in digits) {
            wing *= WING_DIGIT.getOrElse(digit) { 0.02f }
            repeat(min(count, MAX_VOTES)) { wing *= right; nothing *= 0.3f }
        }
        out += Digit(Kind.WING, 0, wing)
        out += Digit(Kind.NOTHING, 0, nothing)
        val total = out.sumOf { it.probability.toDouble() }.toFloat()
        return if (total <= 0f) listOf(Digit(Kind.NOTHING, 0, 1f)) else out.map { it.copy(probability = it.probability / total) }
    }

    /**
     * The leading digits on one floor and how many rooms carry each. One room out of step with the rest is
     * a misreading ("229" read as "329"), which any scheme allows: only a digit seen twice is a block.
     */
    private fun digitsOf(plates: List<ReadPlate>): Map<Int, Int> {
        val counts = plates.distinctBy { it.number }.groupingBy { it.number / 100 }.eachCount()
        val most = counts.maxOfOrNull { it.value } ?: return counts
        return if (most < 2) counts else counts.filterValues { it >= 2 && it * STRAY_DIGIT_RATIO >= most }
    }

    /** If the leading digit is the floor: the chance this floor is the destination's. */
    private fun isWantedFloor(e: AddressEvidence, offset: Int): Float {
        val want = e.target / 100
        val digits = digitsOf(e.plates.filter { it.floor == e.floor && it.number >= 100 })
        val top = digits.maxByOrNull { it.value }
        if (top != null) return if (top.key == want) 1f else 0f
        labelNumber(e.floor)?.let { return if (it - offset == want) 1f else 0f }
        return UNSEEN_FLOOR_IS_WANTED
    }

    // ------------------------------------------------------------------ the floor

    private class OnFloor(val places: List<Place>, val frontiers: List<Float>, val nowhere: Float, val unsearched: Float)

    /** Weighted running means and spreads of (number, distance) pairs. */
    private class Sums {
        var weight = 0f; var n = 0f; var t = 0f
        /** Sums of products about the means. */
        var nn = 0f; var nt = 0f; var tt = 0f
        fun add(number: Float, distance: Float, k: Float) {
            weight += k
            val dn = number - n
            val dt = distance - t
            n += dn * k / weight
            t += dt * k / weight
            nn += k * dn * (number - n); nt += k * dn * (distance - t); tt += k * dt * (distance - t)
        }
    }

    /** A run of numbers along one wall: number = [number] + [perMeter] * distance along [axis] from [origin]. */
    private class Run(val origin: Vec2, val axis: Vec2, val number: Float, val perMeter: Float, val alternating: Boolean, val parity: Int) {
        val across = Vec2(-axis.z, axis.x)
        var weight = 0f
        var first = 0f
        var last = 0f
        /** Where the facing wall is, across from this one: known once a plate on it was read. */
        var facingWall: Float? = null
        fun along(p: Vec2) = (p - origin).dot(axis)
        /** Plates beside it, that it explains or fails to. */
        var plates = 0
        fun side(p: Vec2) = (p - origin).dot(across)
        /** Where the destination falls along it, and how sure that is, from the plates it explains. */
        var destination = 0f
        var sigma = 1f
        val spot get() = origin + axis * destination
    }

    private fun onThisFloor(e: AddressEvidence, digits: List<Digit>): OnFloor {
        val plates = e.plates.filter { it.floor == e.floor }
        // Rooms of another block say nothing about where this block's numbers run.
        val block = plates.filter { it.number / 100 == e.target / 100 }
        val runs = runs(block, e.target)
        val total = runs.sumOf { it.weight.toDouble() }.toFloat()
        // A scheme this belief has no name for: two plates always fit some run, so only the plates beyond
        // the two that proposed it count against the unknown.
        val explained = max(0, (runs.maxOfOrNull { it.plates } ?: 0) - 2)
        val unknown = if (runs.isEmpty()) 1f else UNKNOWN_SCHEME * Math.pow(UNKNOWN_FIT.toDouble(), explained.toDouble()).toFloat().let { it / (UNKNOWN_SCHEME * it + total) }

        val raw = ArrayList<Place>()
        var spread = unknown
        // One hypothesis of its own: the run along the latest plates, whatever the others say.
        val fitShare = if (e.fitted != null && runs.isNotEmpty()) FITTED_SHARE else 0f
        if (fitShare > 0f) for ((dx, dz) in FITTED_SPREAD) raw += Place(e.fitted!! + Vec2(dx, dz), null, (1f - unknown) * fitShare / FITTED_SPREAD.size)
        for (r in runs) {
            val share = (1f - unknown) * (1f - fitShare) * r.weight / total
            spread += share - place(r, share, e, raw)
        }
        // Mass with no address: behind a door never read, or beyond what has been seen.
        // One door is one room; one way on leads to several.
        val doorShare = e.unreadDoors.map { near(it, plates, e.target) }
        val wayShare = e.frontiers.map { ROOMS_BEYOND * near(it, plates, e.target) }
        val shares = doorShare.sum() + wayShare.sum()
        for ((i, d) in e.unreadDoors.withIndex()) raw += Place(d, null, spread * doorShare[i] / shares)
        val frontiers = wayShare.map { spread * it / shares }
        val nowhere = if (shares > 0f) 0f else spread

        val weighed = raw.map { it.copy(weight = it.weight * survives(it, e, plates)) }.filter { it.weight > 1e-5f }
        val unsearched = weighed.sumOf { it.weight.toDouble() }.toFloat() + frontiers.sum() + nowhere * NOWHERE_LEFT
        if (unsearched <= 0f) return OnFloor(emptyList(), frontiers, 1f, 0f)
        return OnFloor(
            weighed.map { it.copy(weight = it.weight / unsearched) }, frontiers.map { it / unsearched },
            nowhere * NOWHERE_LEFT / unsearched, unsearched.coerceIn(0f, 1f),
        )
    }

    /**
     * How well a place whose own number is unknown suits the destination, from the plates around it: rooms
     * near one another have near numbers, whatever the scheme. Nothing read nearby leaves it open.
     */
    private fun near(at: Vec2, plates: List<ReadPlate>, target: Int): Float {
        val around = plates.filter { it.position.distanceTo(at) <= NEIGHBOUR_METERS }.sortedBy { it.position.distanceTo(at) }.take(4)
        if (around.size < 2) return NEIGHBOURS_UNKNOWN
        val gap = around.map { abs(it.number - target) }.sorted()[1]
        return when {
            gap <= 8 -> 1f
            gap <= 20 -> 0.6f
            gap <= 50 -> 0.25f
            else -> 0.08f
        }
    }

    /** Candidate runs, each proposed by two plates and weighted by how every plate beside it fits. */
    private fun runs(plates: List<ReadPlate>, target: Int): List<Run> {
        val used = plates.takeLast(MAX_PLATES)
        val out = ArrayList<Run>()
        for (i in used.indices) for (j in i + 1 until used.size) {
            val (a, b) = if (used[i].number <= used[j].number) used[i] to used[j] else used[j] to used[i]
            val apart = b.position - a.position
            val meters = apart.length()
            val step = b.number - a.number
            if (meters < MIN_PAIR_METERS || meters > MAX_PAIR_METERS || step == 0) continue
            val perMeter = step / meters
            // One room every 2.5 to 13 metres of wall.
            val rooms = 1f / perMeter
            val axis = apart.normalized()
            // Odd and even on facing walls, so one wall steps by two; or one unbroken run along a wall.
            if (step % 2 == 0 && 2f * rooms in ROOM_WIDTH) out += Run(a.position, axis, a.number.toFloat(), perMeter, alternating = true, parity = a.number % 2)
            if (rooms in ROOM_WIDTH) out += Run(a.position, axis, a.number.toFloat(), perMeter, alternating = false, parity = -1)
        }
        for (r in out) score(r, used, target)
        val best = out.maxOfOrNull { it.weight } ?: return emptyList()
        // Many pairs propose the same run; keep its best-fitted copy, or the crowd would outvote the prior.
        val kept = ArrayList<Run>()
        for (r in out.sortedByDescending { it.weight }) {
            if (r.weight < best * 1e-3f || kept.size >= MAX_RUNS) break
            if (kept.none { it.alternating == r.alternating && it.spot.distanceTo(r.spot) <= SAME_SPOT_METERS }) kept += r
        }
        return kept
    }

    private fun score(r: Run, plates: List<ReadPlate>, target: Int) {
        // Numbering skips and drifts: plates numbered near the destination say most about where it is.
        // Each wall keeps its own offset: 202 faces 201, so the two walls are one run a number apart.
        val walls = arrayOf(Sums(), Sums())
        var w = if (r.alternating) PRIOR_ALTERNATING else 1f - PRIOR_ALTERNATING
        var lo = Float.MAX_VALUE
        var hi = -Float.MAX_VALUE
        var facing = 0f
        var facingCount = 0
        var beside = 0
        for (p in plates) {
            val side = r.side(p.position)
            val t = r.along(p.position)
            val sameWall = abs(side) <= WALL_SLACK_METERS
            val otherWall = !sameWall && abs(side) <= CORRIDOR_WIDTH_METERS
            if (!sameWall && !otherWall) continue
            beside++
            val error = abs(p.number - (r.number + r.perMeter * t))
            val local = exp(-abs(p.number - target) / LOCAL_NUMBERS)
            val slack = 1f + DRIFT_PER_METER * abs(t)
            val fits = when {
                r.alternating -> error <= NUMBER_SLACK * slack && (p.number % 2 == r.parity) == sameWall
                sameWall -> error <= NUMBER_SLACK / 2f * slack
                // An unbroken run says nothing of the facing wall, but chance would seldom look alternating.
                else -> { w *= FACING_UNEXPLAINED; continue }
            }
            w *= if (fits) FIT else Math.pow(MISFIT.toDouble(), 0.3 + 0.7 * local).toFloat()
            if (fits) {
                val n = (p.number - target).toFloat(); val k = local + 0.02f
                walls[if (r.alternating) p.number % 2 else 0].add(n, t, k)
                lo = min(lo, t); hi = max(hi, t)
                if (otherWall) { facing += side; facingCount++ }
            }
        }
        r.weight = w
        // Distance along the wall as a line in the number, fitted to what it explains; at the destination, n = 0.
        val spread = walls[0].nn + walls[1].nn
        val slope = if (spread > 1e-3f) (walls[0].nt + walls[1].nt) / spread else 1f / r.perMeter
        val own = walls[if (r.alternating) target % 2 else 0].takeIf { it.weight > 0f } ?: walls.maxBy { it.weight }
        r.destination = own.t - slope * own.n
        val residual = walls.sumOf { (it.tt - 2f * slope * it.nt + slope * slope * it.nn).toDouble() }.toFloat() / (walls[0].weight + walls[1].weight)
        r.sigma = max(POSITION_SIGMA_METERS, kotlin.math.sqrt(max(0f, residual)))
        r.plates = beside
        r.first = if (lo <= hi) lo else 0f
        r.last = if (lo <= hi) hi else 0f
        if (facingCount > 0) r.facingWall = facing / facingCount
    }

    /**
     * Lays [share] where [r] puts the destination, and returns how much of it that accounts for. The
     * layout is what decides: beyond the plates seen, the corridor may have ended first.
     */
    private fun place(r: Run, share: Float, e: AddressEvidence, out: ArrayList<Place>): Float {
        val t = r.destination
        // The corridor is known as far as its plates, and as far as anyone has walked along it.
        var first = r.first
        var last = r.last
        for (look in e.looks) if (look.floor == e.floor && abs(r.side(look.position)) <= CORRIDOR_WIDTH_METERS) {
            val at = r.along(look.position)
            first = min(first, at); last = max(last, at)
        }
        val beyond = max(0f, max(first - t, t - last))
        val onWard = if (t > last) 1f else -1f
        val edge = r.origin + r.axis * (if (t > last) last else first)
        val goesOn = e.frontiers.any { f ->
            val to = f - edge
            to.dot(r.axis) * onWard > 0f && abs(to.dot(r.across)) <= CORRIDOR_WIDTH_METERS + 1f
        }
        // It has ended only if someone went and saw: seeing no way on from far off says nothing.
        val sawEnd = !goesOn && e.looks.any { it.floor == e.floor && it.position.distanceTo(edge) <= SAW_END_METERS && Vec2.fromYaw(it.yawRadians).dot(r.axis) * onWard > 0.8f }
        // Summed over every length the corridor may still have: exponential, so P(at least `beyond`).
        val exists = if (beyond <= 2f) 1f else exp(-beyond / LENGTH_SCALE_METERS) * (if (sawEnd) ENDED_ANYWAY else 1f)
        val mass = share * exists
        if (mass < 1e-4f) return 0f
        val walls: List<Pair<Float, Float>> = when {
            !r.alternating || e.target % 2 == r.parity -> listOf(0f to 1f)
            r.facingWall != null -> listOf(r.facingWall!! to 1f)
            else -> listOf(TYPICAL_WIDTH_METERS to 0.5f, -TYPICAL_WIDTH_METERS to 0.5f)
        }
        val spread = r.sigma + SIGMA_PER_METER * max(0f, max(r.first - t, t - r.last))
        val inward = r.facingWall ?: 0f
        for ((side, part) in walls) {
            val steps = listOf(-1.5f to 0.13f, -0.75f to 0.22f, 0f to 0.3f, 0.75f to 0.22f, 1.5f to 0.13f)
            // Out of the wall, into the corridor: towards the other wall, when it is known which side that is.
            val towards = if (side != 0f) -side else inward
            val normal = if (towards == 0f) null else if (towards > 0f) r.across else r.across * -1f
            for ((z, q) in steps) out += Place(r.origin + r.axis * (t + z * spread) + r.across * side, normal, mass * part * q)
        }
        return mass
    }

    /** The chance the destination could still be at [p]: doors read as another room, and looks that read nothing. */
    private fun survives(p: Place, e: AddressEvidence, plates: List<ReadPlate>): Float {
        var s = 1f
        plates.filter { it.number != e.target && it.position.distanceTo(p.position) <= SAME_DOOR_METERS }
            .minByOrNull { it.position.distanceTo(p.position) }
            ?.let { s *= if (oneOff(it.number, e.target)) reading.misreadRate else reading.misreadRate / 100f }
        // A door seen and not read is as likely as before against the others: any plate there would have
        // gone unread. Bare wall looked at is another matter.
        val unreadDoor = e.unreadDoors.any { it.distanceTo(p.position) <= SAME_DOOR_METERS }
        if (usesLooks && !unreadDoor) s *= LookMap.missChance(e.looks, e.floor, p.position, p.normal, reading)
        return s
    }

    private fun oneOff(a: Int, b: Int): Boolean {
        val x = a.toString(); val y = b.toString()
        return x.length == y.length && x.zip(y).count { (p, q) -> p != q } == 1
    }

    companion object {
        /** A floor label as a number: "3" is 3, "G" (ground) is 0; anything else unknown. */
        fun labelNumber(label: String?): Int? = when {
            label == null -> null
            label.equals("G", ignoreCase = true) -> 0
            else -> label.toIntOrNull()
        }

        fun labelOf(number: Int): String = if (number == 0) "G" else number.toString()

        // Priors: assumptions about buildings in general, set before any run and stated in the paper.
        private const val PRIOR_FLOOR = 0.85f
        private const val PRIOR_WING = 0.10f
        private const val PRIOR_NOTHING = 0.05f
        private val OFFSET_PRIOR = listOf(0 to 0.7f, 1 to 0.18f, -1 to 0.12f)
        private val WING_DIGIT = listOf(0.02f, 0.5f, 0.25f, 0.15f)
        private const val UNNAMED_FLOOR_DIGIT = 0.2f
        private const val UNSEEN_FLOOR_IS_WANTED = 0.25f
        private const val MISSING_BUTTON = 0.01f
        private const val STAY_ON_START = 0.9f
        /** Plates on one floor are one decision by whoever numbered it: only so many count as independent. */
        private const val MAX_VOTES = 4
        /** A digit this many times rarer than the commonest is misreadings, however many. */
        private const val STRAY_DIGIT_RATIO = 6

        private const val UNKNOWN_SCHEME = 0.6f
        /** How well an unnamed scheme predicts one more plate, against a run that fits it. */
        private const val UNKNOWN_FIT = 0.4f
        private const val SAME_SPOT_METERS = 1.5f
        private const val PRIOR_ALTERNATING = 0.75f
        private const val FIT = 1f
        private const val MISFIT = 0.12f
        private const val FACING_UNEXPLAINED = 0.5f
        private const val NUMBER_SLACK = 1.6f
        private const val MIN_PAIR_METERS = 2f
        private const val MAX_PAIR_METERS = 40f
        private val ROOM_WIDTH = 2.5f..13f
        private const val WALL_SLACK_METERS = 1.0f
        private const val CORRIDOR_WIDTH_METERS = 5f
        private const val TYPICAL_WIDTH_METERS = 2.5f
        private const val MAX_PLATES = 24
        private const val MAX_RUNS = 12

        private const val LENGTH_SCALE_METERS = 40f
        private const val SAW_END_METERS = 4f
        private const val ENDED_ANYWAY = 0.05f
        private const val POSITION_SIGMA_METERS = 1.0f
        private const val SIGMA_PER_METER = 0.08f
        private const val LOCAL_NUMBERS = 12f
        private const val FITTED_SHARE = 0.4f
        private val FITTED_SPREAD = listOf(0f to 0f, 1.5f to 0f, -1.5f to 0f, 0f to 1.5f, 0f to -1.5f)
        private const val DRIFT_PER_METER = 0.04f
        private const val SAME_DOOR_METERS = 1.2f
        private const val ROOMS_BEYOND = 4f
        private const val NOWHERE_LEFT = 0.2f
        private const val NEIGHBOUR_METERS = 9f
        private const val NEIGHBOURS_UNKNOWN = 0.6f
    }
}
