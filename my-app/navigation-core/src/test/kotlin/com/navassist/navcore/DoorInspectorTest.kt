package com.navassist.navcore

import com.navassist.navcore.geometry.Pose3D
import com.navassist.navcore.geometry.Vec2
import com.navassist.navcore.planning.DoorInspector
import com.navassist.navcore.state.NavigationCommand
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DoorInspectorTest {

    private val config = NavigationConfig(inspectsDoors = true, expectedDoorLookMeters = 2.5f)
    private val inspector = DoorInspector(config)

    /** At the origin, turned [yaw] radians clockwise from the way a door ahead would lie. */
    private fun pose(yaw: Float = 0f) = Pose3D(0f, 1.3f, 0f, yaw)
    private fun ahead(meters: Float) = Vec2.fromYaw(0f) * meters

    @Test
    fun `turns towards a glimpse the short way, then holds and looks`() {
        assertEquals(NavigationCommand.TURN_LEFT, inspector.step(pose(1.2f), 0, ahead(1.5f), null).command)
        assertFalse(inspector.facing)
        assertEquals(NavigationCommand.TURN_RIGHT, inspector.step(pose(-0.8f), 100, ahead(1.5f), null).command)
        assertEquals(NavigationCommand.SCAN, inspector.step(pose(0f), 200, ahead(1.5f), null).command)
        assertTrue(inspector.facing)
    }

    @Test
    fun `leaves a glimpse alone until near it`() {
        assertNull(inspector.step(pose(), 0, ahead(config.glimpseFaceMeters + 0.5f), null).command)
    }

    @Test
    fun `a glimpse has its time and no more`() {
        inspector.step(pose(), 0, ahead(1f), null)
        assertEquals(NavigationCommand.SCAN, inspector.step(pose(), config.doorLookMillis, ahead(1f), null).command)
        val end = inspector.step(pose(), config.doorLookMillis + 1, ahead(1f), null)
        assertNull(end.command)
        assertTrue(end.glimpseSpent)
        assertFalse(inspector.facing)
    }

    @Test
    fun `ends as soon as the glimpse is placed`() {
        inspector.step(pose(), 0, ahead(1f), null)
        val end = inspector.step(pose(), 500, null, null)
        assertNull(end.command)
        assertFalse(end.glimpseSpent)
    }

    @Test
    fun `an expected door is looked at once, not again and again`() {
        assertEquals(NavigationCommand.SCAN, inspector.step(pose(), 0, null, ahead(2f)).command)
        assertFalse(inspector.step(pose(), config.doorLookMillis + 1, null, ahead(2f)).glimpseSpent)
        assertNull(inspector.step(pose(), config.doorLookMillis + 100, null, ahead(2.3f)).command)
        val later = config.doorLookMillis + 1 + config.expectedDoorMemoryMillis + 1
        assertEquals(NavigationCommand.SCAN, inspector.step(pose(), later, null, ahead(2f)).command)
    }

    @Test
    fun `reading the plate while looking at an expected door starts a look of its own`() {
        inspector.step(pose(), 0, null, ahead(2f))
        inspector.step(pose(), 5_000, ahead(1.5f), null)
        assertEquals(NavigationCommand.SCAN, inspector.step(pose(), 5_000 + config.doorLookMillis, ahead(1.5f), null).command)
    }
}
