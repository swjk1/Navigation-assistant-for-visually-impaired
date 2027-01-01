package com.navassist.navcore

import com.navassist.navcore.belief.AddressBelief
import com.navassist.navcore.belief.AddressEvidence
import com.navassist.navcore.belief.Look
import com.navassist.navcore.belief.LookMap
import com.navassist.navcore.belief.ReadPlate
import com.navassist.navcore.belief.ReadingModel
import com.navassist.navcore.geometry.Vec2
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AddressBeliefTest {

    private val belief = AddressBelief()

    /** A corridor along +z, 3 m wide: odd numbers on the wall at x = 0, even at x = 3, a room every 5 m. */
    private fun corridor(vararg numbers: Int, floor: String? = null) = numbers.map { n ->
        ReadPlate(n, Vec2(if (n % 2 == 1) 0f else 3f, ((n % 100 + 1) / 2) * 5f), floor)
    }

    private fun evidence(
        target: Int, plates: List<ReadPlate>, floor: String? = null, frontiers: List<Vec2> = emptyList(), looks: List<Look> = emptyList(),
        unread: List<Vec2> = emptyList(), missing: Set<String> = emptySet(), start: String? = null, here: Vec2 = Vec2(1.5f, 10f),
    ) = AddressEvidence(target, plates, unread, frontiers, looks, here, floor, missing, start)

    private fun AddressBelief.Result.near(p: Vec2, radius: Float = 3f) = places.filter { it.position.distanceTo(p) <= radius }.sumOf { it.weight.toDouble() }.toFloat()
    private fun AddressBelief.Result.total() = thisFloor + otherFloors.values.sum() + elsewhere

    @Test
    fun `everything it believes sums to one`() {
        val cases = listOf(
            evidence(209, emptyList()),
            evidence(209, corridor(201, 202, 203, 205), frontiers = listOf(Vec2(1.5f, 20f))),
            evidence(409, corridor(201, 202, 203, 205), unread = listOf(Vec2(0f, 20f))),
            evidence(209, corridor(201, 202, floor = "1") + corridor(301, 303, floor = "2"), floor = "2", start = "1"),
            evidence(209, corridor(201, 203), looks = (0..40).map { Look(Vec2(1.5f, it.toFloat()), -1.57f, null) }),
        )
        for (e in cases) assertEquals(1f, belief.compute(e).total(), 1e-3f, "$e")
    }

    @Test
    fun `a run of numbers points to the door that continues it`() {
        val r = belief.compute(evidence(209, corridor(201, 202, 203, 204, 205, 206)))
        val there = r.near(Vec2(0f, 25f))
        assertTrue(there > 0.4f, "only $there where 209 should be")
        assertTrue(there > 5f * r.near(Vec2(3f, 25f), 1.5f), "on the odd wall, not the even one")
    }

    @Test
    fun `a door read as another room is all but ruled out, one misread away a little less`() {
        val plates = corridor(201, 202, 203, 204, 205, 206)
        val free = belief.compute(evidence(209, plates)).near(Vec2(0f, 25f), 1.3f)
        val taken = belief.compute(evidence(209, plates + ReadPlate(251, Vec2(0f, 25f), null))).near(Vec2(0f, 25f), 1.1f)
        val similar = belief.compute(evidence(209, plates + ReadPlate(208, Vec2(0f, 25f), null))).near(Vec2(0f, 25f), 1.1f)
        assertTrue(taken < 0.1f * free, "$taken against $free")
        assertTrue(similar > taken, "208 may be 209 misread")
    }

    @Test
    fun `looking at bare wall counts against it, but a door seen and never read keeps its weight`() {
        val plates = corridor(201, 202, 203, 204, 205, 206)
        // Walking past the stretch where 209 should be, facing its wall.
        val facing = (36..64).map { Look(Vec2(2f, it / 2f), -1.5708f, null) }
        val at = Vec2(0f, 25f)
        val before = belief.compute(evidence(209, plates, frontiers = listOf(Vec2(1.5f, 40f)))).near(at, 2f)
        val bare = belief.compute(evidence(209, plates, frontiers = listOf(Vec2(1.5f, 40f)), looks = facing)).near(at, 2f)
        val door = belief.compute(evidence(209, plates, frontiers = listOf(Vec2(1.5f, 40f)), looks = facing, unread = listOf(at))).near(at, 2f)
        assertTrue(bare < 0.5f * before, "$bare after looking, $before before")
        assertTrue(door > 0.8f * before, "$door for an unread door, $before before")
        val blind = AddressBelief(usesLooks = false).compute(evidence(209, plates, frontiers = listOf(Vec2(1.5f, 40f)), looks = facing)).near(at, 2f)
        // Having walked there still shows that the corridor goes on that far.
        assertTrue(blind >= before, "the ablation takes nothing away: $blind, $before before")
    }

    @Test
    fun `another floor's digit sends it there, by the lift's own label`() {
        val r = belief.compute(evidence(409, corridor(201, 202, 203, 205)))
        assertEquals("4", r.otherFloors.maxBy { it.value }.key)
        assertTrue(r.otherFloors.getValue("4") > r.thisFloor)
        // Floor "3" holds the 2xx rooms: the labels run one ahead, so the 4xx rooms are on "5".
        val shifted = belief.compute(evidence(409, corridor(201, 202, 203, 205, floor = "3"), floor = "3", start = "3"))
        assertEquals("5", shifted.otherFloors.maxBy { it.value }.key)
    }

    @Test
    fun `a button that does not exist is evidence about the labels`() {
        val plates = corridor(301, 302, 303)
        assertEquals("1", belief.compute(evidence(101, plates)).otherFloors.maxBy { it.value }.key)
        val r = belief.compute(evidence(101, plates, missing = setOf("1")))
        assertEquals("2", r.otherFloors.maxBy { it.value }.key)
    }

    @Test
    fun `the same digit on two floors means it is not the floor`() {
        val r = belief.compute(evidence(209, corridor(101, 102, 103, floor = "1") + corridor(101, 102, 104, floor = "2"), floor = "1", start = "1", frontiers = listOf(Vec2(1.5f, 30f))))
        assertEquals(AddressBelief.Kind.WING, r.digits.maxBy { it.probability }.kind)
        assertTrue(r.thisFloor > 0.5f, "then it is most likely on the floor one started on: ${r.thisFloor}")
    }

    @Test
    fun `one stray digit is a misreading, not another block`() {
        val r = belief.digitMeaning(evidence(209, corridor(201, 202, 203, 205, 206, floor = "2") + ReadPlate(307, Vec2(0f, 20f), "2"), floor = "2"))
        assertEquals(AddressBelief.Kind.FLOOR, r.maxBy { it.probability }.kind)
    }

    @Test
    fun `a corridor seen to end holds little beyond it`() {
        val plates = corridor(201, 202, 203, 204)
        fun beyond(looks: List<Look>) = belief.compute(evidence(221, plates, frontiers = listOf(Vec2(-9f, 0f)), looks = looks)).near(Vec2(0f, 55f), 8f)
        val open = beyond(emptyList())
        val ended = beyond(listOf(Look(Vec2(1.5f, 10f), 0f, null)))
        assertTrue(ended < 0.3f * open, "$ended after seeing the end, $open before")
    }

    @Test
    fun `only looks that could have read a plate count`() {
        val model = ReadingModel()
        val at = Vec2(0f, 0f)
        val out = Vec2(1f, 0f)
        fun miss(x: Float, z: Float, yaw: Float, floor: String? = null) = LookMap.missChance(listOf(Look(Vec2(x, z), yaw, floor)), null, at, out, model)
        assertTrue(abs(miss(2f, 0f, -1.5708f) - (1f - model.readRate)) < 1e-4f, "square on")
        assertEquals(1f, miss(2f, 0f, 1.5708f), "looking away")
        assertEquals(1f, miss(0.3f, -3f, 0f), "along the wall")
        assertEquals(1f, miss(8f, 0f, -1.5708f), "too far")
        assertEquals(1f, miss(2f, 0f, -1.5708f, floor = "2"), "on another floor")
    }
}
