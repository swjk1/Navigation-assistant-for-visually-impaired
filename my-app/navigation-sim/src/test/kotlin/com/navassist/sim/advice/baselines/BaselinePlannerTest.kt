package com.navassist.sim.advice.baselines

import com.navassist.navcore.geometry.Pose3D
import com.navassist.navcore.geometry.Vec2
import com.navassist.navcore.semantic.NavigationTarget
import com.navassist.navcore.state.NavigationStatus
import com.navassist.navcore.strategy.*
import com.navassist.navcore.world.FrontierView
import com.navassist.navcore.world.LandmarkKind
import com.navassist.navcore.world.LandmarkView
import com.navassist.navcore.world.WorldStateSnapshot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BaselinePlannerTest {
    private fun context(
        now: Long = 0,
        frontiers: List<FrontierView> = listOf(FrontierView("east", Vec2(8f, 0f), 8f, 1f, 4), FrontierView("west", Vec2(-8f, 0f), 8f, 1f, 4)),
        landmarks: List<LandmarkView> = emptyList(),
        outcomes: List<ActionOutcome> = emptyList(),
    ) = PlannerContext(
        WorldStateSnapshot(1, now, NavigationTarget.Room("210"), NavigationStatus.EXPLORING,
            Pose3D(0f, 1.4f, 0f, 0f), 0f, now, landmarks, frontiers, emptyList(), null, null, 0),
        outcomes, emptySet(), emptyList(), "test",
    )

    @Test fun malformedReplyFallsBack() {
        assertNull(parseChoice("not json", listOf("east")))
        assertNull(parseChoice("{\"choice\":\"invented\"}", listOf("east")))
        assertEquals("east", parseChoice("{\"choice\":\"east\"}", listOf("east")))
    }

    @Test fun confidenceDecaysAndRulesOutReadPlate() {
        val planner = FollowTheSignsPlanner(alpha = 0.5f)
        val initial = context()
        planner.update(initial, "east")
        val before = planner.goalBelief(initial)!!
        val west = context(now = 1000)
        planner.update(west, "west")
        val after = planner.goalBelief(west)!!
        val eastBefore = before.places.filter { it.position.x > 0 }.sumOf { it.weight.toDouble() }
        val eastAfter = after.places.filter { it.position.x > 0 }.sumOf { it.weight.toDouble() }
        assertTrue(eastAfter < eastBefore)
        val plate = LandmarkView("other", LandmarkKind.PLATE, "211", Vec2(8f, 0f), 8f, 1, 1, 0, 0)
        val withPlate = context(now = 2000, landmarks = listOf(plate))
        planner.update(withPlate, "east")
        assertFalse(planner.goalBelief(withPlate)!!.places.any { it.position.x == 9f && it.position.z == 1f })
    }

    @Test fun visitedLandmarksAreNotChosenAgain() {
        val planner = ReasonNavStylePlanner()
        val first = context()
        assertEquals("east", planner.decide(first)?.targetId)
        val outcome = ActionOutcome("one", Skill.EXPLORE_FRONTIER, "east", OutcomeStatus.FAILED,
            "blocked", 0f, 1000, emptyList(), 1000)
        assertEquals("west", planner.decide(context(now = 1000, outcomes = listOf(outcome)))?.targetId)
    }

    @Test fun aVerificationUnderWayIsLeftToFinish() {
        val verifying = StrategicSubgoal("v", Skill.VERIFY_DESTINATION, "plate-1")
        val seen = context().copy(targetLandmarks = listOf("plate-1"))
        for (planner in listOf<LongTermPlanner>(FollowTheSignsPlanner(), ReasonNavStylePlanner())) {
            assertEquals(Skill.VERIFY_DESTINATION, planner.decide(seen)?.skill)
            assertNull(planner.decide(seen.copy(active = verifying)))
        }
    }

    @Test fun aDoorIsInspectedByItsPlateAndApproachedWithoutOne() {
        val door = LandmarkView("door-1", LandmarkKind.DOOR, null, Vec2(3f, 0f), 3f, 0, 1, 0, 0)
        val plate = LandmarkView("plate-1", LandmarkKind.PLATE, null, Vec2(3.5f, 0f), 3.5f, 0, 1, 0, 0)
        assertEquals(Skill.GO_TO_LANDMARK, ReasonNavStylePlanner().decide(context(frontiers = emptyList(), landmarks = listOf(door)))?.skill)
        val both = ReasonNavStylePlanner().decide(context(frontiers = emptyList(), landmarks = listOf(door, plate)))
        assertEquals(Skill.INSPECT_ROOM_LABEL, both?.skill)
        assertEquals("plate-1", both?.targetId)
    }

    @Test fun aReadPlateIsNotOfferedAgainFromAnEarlierGlimpse() {
        val glimpse = LandmarkView("plate-1", LandmarkKind.PLATE, null, Vec2(3f, 0f), 3f, 0, 1, 0, 0)
        val read = LandmarkView("plate-2", LandmarkKind.PLATE, "106", Vec2(4.2f, 0f), 4.2f, 1, 1, 0, 0)
        val here = FrontierView("here", Vec2(0.5f, 0f), 0.5f, 1f, 4)
        assertNull(ReasonNavStylePlanner().decide(context(frontiers = listOf(here), landmarks = listOf(glimpse, read))))
        val ahead = FrontierView("ahead", Vec2(8f, 0f), 8f, 1f, 4)
        assertEquals("ahead", ReasonNavStylePlanner().decide(context(frontiers = listOf(here, ahead), landmarks = listOf(glimpse, read)))?.targetId)
    }

    @Test fun signsSteerEveryTimeTheyAreAskedAndNeverSwitchOff() {
        val a = LandmarkView("a", LandmarkKind.PLATE, "204", Vec2(0f, 4f), 4f, 1, 1, 0, 0)
        val b = LandmarkView("b", LandmarkKind.PLATE, "206", Vec2(4f, 4f), 5f, 1, 1, 0, 0)
        val planner = FollowTheSignsPlanner()
        val timeouts = (1..3).map { ActionOutcome("$it", Skill.EXPLORE_FRONTIER, "east", OutcomeStatus.TIMED_OUT, "slow", 0f, 8000, emptyList(), 1000) }
        for (t in 0L..5L) {
            val c = context(now = t * 10_000, landmarks = listOf(a, b), outcomes = timeouts)
            planner.decide(c)
            assertEquals("east", planner.lastAnswer)
            assertTrue(planner.steering(c).single().position.x > 0f)
        }
        assertEquals(planner.consulted, planner.steered)
    }

    @Test fun activeBehaviorsAreNotSuperseded() {
        val activeFrontier = StrategicSubgoal("in-progress", Skill.EXPLORE_FRONTIER, "east")
        val activeInspection = StrategicSubgoal("reading", Skill.INSPECT_ROOM_LABEL, "door")
        assertNull(FollowTheSignsPlanner().decide(context().copy(active = activeFrontier)))
        assertNull(ReasonNavStylePlanner().decide(context().copy(active = activeInspection)))
    }

    @Test fun promptsUseObservedLandmarksOnly() {
        val plate = LandmarkView("p1", LandmarkKind.PLATE, "205", Vec2(2f, 4f), 4f, 1, 1, 0, 0)
        val text = FollowTheSignsPlanner().prompt(context(landmarks = listOf(plate)))
        assertTrue("205" in text)
        assertFalse("210 at" in text)
    }
}
