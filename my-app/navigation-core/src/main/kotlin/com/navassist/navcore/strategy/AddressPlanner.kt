package com.navassist.navcore.strategy

import com.navassist.navcore.belief.AddressBelief
import com.navassist.navcore.belief.AddressEvidence
import com.navassist.navcore.belief.ReadPlate
import com.navassist.navcore.geometry.Vec2
import com.navassist.navcore.semantic.NavigationTarget
import com.navassist.navcore.semantic.TargetMatcher
import com.navassist.navcore.world.EvidenceKind
import com.navassist.navcore.world.LandmarkKind

/**
 * Plans by address: holds one belief about where the destination is ([AddressBelief]) and takes the move
 * most likely to find it per second spent. Searching places in decreasing order of
 *
 *     P(it is there) * P(found | there) / time to search there
 *
 * minimises the expected time to find something that does not move, when searches are independent; the
 * planner re-ranks on every new piece of evidence, so it only ever commits to the first.
 *
 * The moves are whole searches, not single glances: this floor, another floor by the lift, or back to a
 * door passed without its plate having been readable. Within this floor, exploration stays with the
 * tactical layer, steered by the belief. Only for numbered rooms; anything else is left to the tactics.
 */
class AddressPlanner(
    private val belief: AddressBelief = AddressBelief(),
    /** False replaces the comparison of moves with a fixed rule: ride when another floor is likelier. */
    private val comparesMoves: Boolean = true,
    /** Whether going back to a door passed unread is one of the moves. */
    private val looksBack: Boolean = false,
) : LongTermPlanner, GoalBeliefSource {

    /** The last belief computed, for logs. */
    var last: AddressBelief.Result? = null
        private set

    private var headingFor: String? = null

    /** Ways on seen and not yet taken, by floor: the engine's own map scrolls, and forgets them. */
    private val waysOn = HashMap<String?, ArrayList<Vec2>>()
    /** Places gone back to for a look: a door that could not be read then will hardly be read now. */
    private val lookedBack = ArrayList<Vec2>()

    override fun reset() {
        last = null
        headingFor = null
        waysOn.clear()
        lookedBack.clear()
    }

    /** Takes in the ways on visible now, and drops remembered ones that have been walked to or have closed. */
    private fun rememberWays(context: PlannerContext) {
        val floor = context.snapshot.floor ?: context.startFloor
        if (floor != null) waysOn.remove(null)?.let { waysOn.getOrPut(floor) { ArrayList() } += it }
        val known = waysOn.getOrPut(floor) { ArrayList() }
        val here = context.snapshot.pose.position2D
        val now = context.snapshot.frontiers.map { it.centroid }
        known.removeAll { old ->
            now.any { it.distanceTo(old) <= SAME_WAY_METERS } || old.distanceTo(here) <= IN_VIEW_METERS ||
                context.looks.any { it.floor == floor && it.position.distanceTo(old) <= WALKED_METERS }
        }
        known += now
        while (known.size > MAX_WAYS) known.removeAt(0)
    }

    override fun goalBelief(context: PlannerContext): GoalBelief? {
        val evidence = evidenceOf(context) ?: return null
        val r = belief.compute(evidence)
        val places = r.places.map { WeightedPlace(it.position, null, it.weight) } +
            r.beyondFrontiers.mapIndexedNotNull { i, w -> if (w > 0f) WeightedPlace(evidence.frontiers[i], null, w, beyond = true) else null }
        // Another floor's mass has no place on it yet: it is told by floor, at the lift if one is known.
        val lift = context.snapshot.landmarks.firstOrNull { it.kind == LandmarkKind.ELEVATOR }?.position ?: evidence.here
        val others = r.otherFloors.map { (label, w) -> WeightedPlace(lift, label, w) }
        return GoalBelief.normalised(places + others, r.elsewhere)
    }

    override fun decide(context: PlannerContext): StrategicSubgoal? {
        rememberWays(context)
        val evidence = evidenceOf(context) ?: return null
        val r = belief.compute(evidence).also { last = it }
        val active = context.active
        // Found, or on the way to being found.
        if (context.snapshot.targetPosition != null || context.destinationVerified) return null
        // A ride, once at the door, is not reconsidered.
        if (active?.skill == Skill.TAKE_LIFT) return null

        val snapshot = context.snapshot
        val lift = snapshot.landmarks.filter { it.kind == LandmarkKind.ELEVATOR }.minByOrNull { it.distanceMeters }
        val rides = context.outcomes.count { it.skill == Skill.TAKE_LIFT && it.status == OutcomeStatus.SUCCEEDED }
        // Blocked on the way: let exploration move on for a moment, then try from somewhere else.
        val stuck = context.outcomes.lastOrNull()?.let {
            (it.status == OutcomeStatus.BLOCKED || it.status == OutcomeStatus.TIMED_OUT) && snapshot.nowMillis - it.endedAtMillis < COOL_DOWN_MILLIS
        } ?: false
        if (stuck) return null
        val likeliest = r.otherFloors.maxByOrNull { it.value }
        val label = likeliest?.key ?: ""
        val chance = likeliest?.value ?: 0f
        val readHere = evidence.plates.count { it.floor == evidence.floor }
        if (chance > 0f && rides < MAX_RIDES && readHere >= MIN_PLATES) {
            val toLift = if (lift != null) lift.distanceMeters * DETOUR / WALK_SPEED else FIND_LIFT_SECONDS
            val away = chance / (toLift + RIDE_SECONDS + SEARCH_FLOOR_SECONDS)
            val here = r.thisFloor / searchSeconds(evidence)
            // Turning back is not free: what has been set out for needs to be clearly beaten.
            val bar = if (headingFor == label) 1f / COMMITMENT else COMMITMENT
            val go = if (comparesMoves) away > here * bar else chance > r.thisFloor
            if (go) {
                headingFor = label
                return ride(label, lift?.id, chance, active)
            }
        }
        headingFor = null
        val back = if (looksBack) lookBack(evidence, r, active) else null
        // The search for a lift was for a belief no longer held.
        if (back == null && active?.searchFor != null) return StrategicSubgoal(id = "", skill = Skill.EXPLORE_FRONTIER, purpose = "search this floor after all", maxDurationMillis = 1_000)
        return back
    }

    private fun ride(label: String, liftId: String?, chance: Float, active: StrategicSubgoal?): StrategicSubgoal? {
        val why = "the destination is on floor $label with probability %.2f".format(chance)
        if (liftId == null) {
            if (active?.searchFor == NavigationTarget.Elevator) return null
            return StrategicSubgoal(id = "", skill = Skill.EXPLORE_FRONTIER, searchFor = NavigationTarget.Elevator, purpose = "find a lift: $why", maxTravelMeters = 200f, maxDurationMillis = 180_000)
        }
        return StrategicSubgoal(id = "", skill = Skill.TAKE_LIFT, targetId = liftId, floorLabel = label, purpose = why, maxTravelMeters = 120f, maxDurationMillis = 150_000)
    }

    /**
     * Back to a place already passed where the destination may be and no look could have read its plate.
     * Worth it only against what lies ahead, which the tactics are walking towards anyway.
     */
    private fun lookBack(e: AddressEvidence, r: AddressBelief.Result, active: StrategicSubgoal?): StrategicSubgoal? {
        if (active?.skill == Skill.GO_TO_PLACE) return null
        val ahead = e.frontiers.indices.maxOfOrNull { i -> r.beyondFrontiers[i] * FOUND_BEYOND / (e.frontiers[i].distanceTo(e.here) * DETOUR / WALK_SPEED + SEARCH_BEYOND_SECONDS) } ?: 0f
        var best: Pair<Vec2, Float>? = null
        var door: Vec2? = null
        for (p in r.places) {
            val from = e.looks.filter { it.floor == e.floor && it.position.distanceTo(p.position) in VIEW_NEAR..VIEW_FAR }
                .minByOrNull { it.position.distanceTo(p.position) + 0.2f * it.position.distanceTo(e.here) } ?: continue
            val mass = r.places.filter { it.position.distanceTo(p.position) <= DOOR_METERS }.sumOf { it.weight.toDouble() }.toFloat()
            if (mass < MIN_LOOK_BACK || lookedBack.any { it.distanceTo(p.position) <= SAME_WAY_METERS }) continue
            val rate = mass * FOUND_AT_DOOR / (from.position.distanceTo(e.here) * DETOUR / WALK_SPEED + LOOK_SECONDS)
            if (rate > (best?.second ?: 0f)) { best = from.position to rate; door = p.position }
        }
        val (at, rate) = best ?: return null
        if (rate <= ahead * COMMITMENT || at.distanceTo(e.here) <= AT_PLACE_METERS) return null
        lookedBack += door!!
        return StrategicSubgoal(id = "", skill = Skill.GO_TO_PLACE, targetPosition = at, purpose = "look at a door passed without being read", maxTravelMeters = 40f, maxDurationMillis = 45_000)
    }

    /** How long this floor may still take: the ways on, and the doors to go back to. */
    private fun searchSeconds(e: AddressEvidence): Float =
        SEARCH_BASE_SECONDS + min(e.frontiers.size, 4) * SEARCH_PER_FRONTIER_SECONDS

    private fun min(a: Int, b: Int) = if (a < b) a else b

    private fun evidenceOf(context: PlannerContext): AddressEvidence? {
        val target = (context.snapshot.goal as? NavigationTarget.Room)?.number ?: return null
        val floor = context.snapshot.floor
        // The ledger never forgets; a plate read on the unnamed floor belongs to it once it is named.
        fun named(f: String?) = f ?: context.startFloor
        val plates = context.events.asSequence()
            .filter { it.kind == EvidenceKind.ROOM_LABEL }
            .groupBy { it.landmarkId ?: "${it.value}@${it.floor}" }
            .mapNotNull { (_, reads) ->
                val value = reads.mapNotNull { it.value }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: return@mapNotNull null
                // A number a digit short or with a letter in it ("40l") is a misreading: the door is as good as unread.
                val number = TargetMatcher.numericPart(value)?.takeIf { it.toString().length == target.toString().length } ?: return@mapNotNull null
                val placed = reads.mapNotNull { it.position }
                val at = if (placed.isNotEmpty()) placed.fold(Vec2.ZERO) { a, p -> a + p } * (1f / placed.size)
                    else reads.last().let { e -> e.observerPosition + (e.bearing ?: Vec2.ZERO) * BEARING_ONLY_METERS }
                ReadPlate(number, at, named(reads.first().floor))
            }
        val missing = context.outcomes.filter { it.skill == Skill.TAKE_LIFT && it.status == OutcomeStatus.FAILED }
            .mapNotNull { Regex("arrived on floor .+, not (.+)$").find(it.reason)?.groupValues?.get(1) }.toSet()
        return AddressEvidence(
            target = target, plates = plates,
            unreadDoors = context.snapshot.unreadSigns.filter { it.kind == LandmarkKind.PLATE }.map { it.position },
            frontiers = waysOn[floor ?: context.startFloor] ?: context.snapshot.frontiers.map { it.centroid },
            looks = context.looks, here = context.snapshot.pose.position2D,
            floor = named(floor), missingFloors = missing, startFloor = context.startFloor,
            fitted = context.numberingTarget,
        )
    }

    private companion object {
        // Times are round numbers for this robot's speed; none was fitted.
        const val WALK_SPEED = 1f
        const val DETOUR = 1.3f
        const val RIDE_SECONDS = 25f
        const val FIND_LIFT_SECONDS = 60f
        const val SEARCH_FLOOR_SECONDS = 80f
        const val SEARCH_BASE_SECONDS = 20f
        const val SEARCH_PER_FRONTIER_SECONDS = 20f
        const val SEARCH_BEYOND_SECONDS = 15f
        const val LOOK_SECONDS = 7f
        const val FOUND_BEYOND = 0.6f
        const val FOUND_AT_DOOR = 0.85f
        const val COMMITMENT = 1.3f
        const val MAX_RIDES = 5
        const val MIN_PLATES = 2
        const val MIN_LOOK_BACK = 0.1f
        const val DOOR_METERS = 1.5f
        const val VIEW_NEAR = 1f
        const val VIEW_FAR = 2.4f
        const val AT_PLACE_METERS = 1f
        const val COOL_DOWN_MILLIS = 12_000L
        const val SAME_WAY_METERS = 2.5f
        const val IN_VIEW_METERS = 4f
        const val WALKED_METERS = 1.5f
        const val MAX_WAYS = 40
        const val BEARING_ONLY_METERS = 2.5f
    }
}
