package com.navassist.navcore

import com.navassist.navcore.geometry.Pose3D
import com.navassist.navcore.geometry.Vec2
import com.navassist.navcore.geometry.Vec3
import com.navassist.navcore.semantic.NavigationTarget
import com.navassist.navcore.semantic.SemanticObservation
import com.navassist.navcore.state.NavigationStatus
import com.navassist.navcore.strategy.ActionOutcome
import com.navassist.navcore.strategy.AddressPlanner
import com.navassist.navcore.strategy.OutcomeStatus
import com.navassist.navcore.strategy.PlannerContext
import com.navassist.navcore.strategy.Skill
import com.navassist.navcore.strategy.StrategicSubgoal
import com.navassist.navcore.strategy.SubgoalExecutor
import com.navassist.navcore.topology.TopologicalMap
import com.navassist.navcore.world.LandmarkKind
import com.navassist.navcore.world.LandmarkView
import com.navassist.navcore.world.WorldModel
import com.navassist.navcore.world.WorldStateSnapshot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class AddressPlannerTest {

    private val world = WorldModel()
    private val pose = Pose3D(1.5f, 1.3f, 8f, 0f)

    private fun read(vararg numbers: Int) {
        for (n in numbers) world.record(
            SemanticObservation.Room(label = n.toString(), confidence = 0.9f, worldPosition = Vec3(if (n % 2 == 1) 0f else 3f, 1.5f, ((n % 100 + 1) / 2) * 5f)),
            1_000, pose, null,
        )
    }

    private fun context(target: String, lift: Boolean = true, outcomes: List<ActionOutcome> = emptyList(), active: StrategicSubgoal? = null, located: Vec2? = null, startFloor: String? = null) = PlannerContext(
        snapshot = WorldStateSnapshot(
            revision = 1, nowMillis = 60_000, goal = NavigationTarget.Room(target), status = NavigationStatus.EXPLORING, pose = pose,
            walkedMeters = 10f, elapsedMillis = 30_000,
            landmarks = if (lift) listOf(LandmarkView("lift-1", LandmarkKind.ELEVATOR, null, Vec2(1.5f, 12f), 4f, 2, 0, 0, 0)) else emptyList(),
            frontiers = emptyList(), unreadSigns = emptyList(), targetPosition = located, targetSource = null, eventCount = world.events.size, floor = world.floor,
        ),
        outcomes = outcomes, refuted = emptySet(), targetLandmarks = emptyList(), trigger = "test", active = active, events = world.events, startFloor = startFloor,
    )

    private fun ride(status: OutcomeStatus, reason: String, endedAt: Long = 0) = ActionOutcome("s", Skill.TAKE_LIFT, "lift-1", status, reason, 1f, 1, emptyList(), endedAt)

    @Test
    fun `rides to the floor the digits name, and looks for a lift when none is known`() {
        read(201, 202, 203)
        val go = assertNotNull(AddressPlanner().decide(context("409")))
        assertEquals(Skill.TAKE_LIFT, go.skill)
        assertEquals("4", go.floorLabel)
        assertEquals(NavigationTarget.Elevator, assertNotNull(AddressPlanner().decide(context("409", lift = false))).searchFor)
    }

    @Test
    fun `stays where the digits match, once located, and before anything is read`() {
        assertNull(AddressPlanner().decide(context("409")))
        read(201, 202, 203)
        assertNull(AddressPlanner().decide(context("209")))
        assertNull(AddressPlanner().decide(context("409", located = Vec2(0f, 20f))))
    }

    @Test
    fun `a missing button changes the floor asked for`() {
        read(301, 302, 303)
        val failed = ride(OutcomeStatus.FAILED, "arrived on floor 4, not 1")
        world.nameFloor("4")
        assertEquals("2", assertNotNull(AddressPlanner().decide(context("105", outcomes = listOf(failed), startFloor = "4"))).floorLabel)
    }

    @Test
    fun `blocked on the way, it lets exploration move on before trying again`() {
        read(201, 202, 203)
        assertNull(AddressPlanner().decide(context("409", outcomes = listOf(ride(OutcomeStatus.BLOCKED, "no route", endedAt = 55_000)))))
        assertNotNull(AddressPlanner().decide(context("409", outcomes = listOf(ride(OutcomeStatus.BLOCKED, "no route", endedAt = 10_000)))))
    }

    @Test
    fun `gives up the search for a lift once the destination is believed to be here`() {
        read(201, 202, 203)
        val searching = StrategicSubgoal("s1", Skill.EXPLORE_FRONTIER, searchFor = NavigationTarget.Elevator)
        assertNull(assertNotNull(AddressPlanner().decide(context("209", active = searching))).searchFor)
    }

    @Test
    fun `its belief is a probability, and asking changes nothing`() {
        read(201, 202, 203)
        val planner = AddressPlanner()
        val first = assertNotNull(planner.goalBelief(context("409")))
        assertEquals(1f, first.elsewhere + first.places.sumOf { it.weight.toDouble() }.toFloat(), 1e-3f)
        assertEquals(first, planner.goalBelief(context("409")))
        assertNull(planner.goalBelief(context("Pharmacy")))
    }

    @Test
    fun `naming the floor keeps what was read on it`() {
        read(201, 202)
        world.nameFloor("3")
        assertEquals(setOf<String?>("3"), world.landmarks.map { it.floor }.toSet())
        assertEquals("3", world.floor)
    }

    @Test
    fun `a subgoal is given up only after standing still`() {
        val executor = SubgoalExecutor(world, TopologicalMap())
        executor.start(StrategicSubgoal("s1", Skill.GO_TO_PLACE, targetPosition = Vec2(9f, 9f)), 1_000, 0f)
        executor.giveUpIfStill(Vec2(0f, 0f), 1_000, 0f)
        executor.giveUpIfStill(Vec2(1f, 0f), 8_000, 1f)
        executor.giveUpIfStill(Vec2(1f, 0f), 12_000, 1f)
        assertNotNull(executor.active)
        executor.giveUpIfStill(Vec2(1f, 0f), 17_100, 1f)
        assertNull(executor.active)
        assertEquals(OutcomeStatus.BLOCKED, executor.history.last().status)
    }
}
