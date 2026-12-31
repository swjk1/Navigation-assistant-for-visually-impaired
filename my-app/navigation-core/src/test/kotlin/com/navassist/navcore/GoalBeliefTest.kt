package com.navassist.navcore

import com.navassist.navcore.geometry.Vec2
import com.navassist.navcore.strategy.GoalBelief
import com.navassist.navcore.strategy.WeightedPlace
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class GoalBeliefTest {

    private fun place(weight: Float, floor: String? = null) = WeightedPlace(Vec2(1f, 2f), floor, weight)

    @Test
    fun `normalising keeps the proportions and the places`() {
        val b = assertNotNull(GoalBelief.normalised(listOf(place(2f), place(1f, "3")), elsewhere = 1f))
        assertEquals(listOf(0.5f, 0.25f), b.places.map { it.weight })
        assertEquals(0.25f, b.elsewhere)
        assertEquals("3", b.places[1].floor)
    }

    @Test
    fun `no weight at all is no belief`() {
        assertNull(GoalBelief.normalised(emptyList()))
        assertNull(GoalBelief.normalised(listOf(place(0f))))
        assertNull(GoalBelief.normalised(listOf(place(Float.NaN))))
    }

    @Test
    fun `everything elsewhere is a belief`() {
        assertEquals(1f, assertNotNull(GoalBelief.normalised(emptyList(), elsewhere = 3f)).elsewhere)
    }

    @Test
    fun `weights that are not probabilities are refused`() {
        assertFails { GoalBelief(listOf(place(0.5f)), elsewhere = 0.2f) }
        assertFails { GoalBelief(listOf(place(-0.5f)), elsewhere = 1.5f) }
        assertFails { GoalBelief.normalised(listOf(place(-1f), place(3f))) }
    }
}
