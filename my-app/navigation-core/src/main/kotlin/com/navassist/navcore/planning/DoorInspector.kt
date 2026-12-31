package com.navassist.navcore.planning

import com.navassist.navcore.NavigationConfig
import com.navassist.navcore.geometry.GeometryUtils
import com.navassist.navcore.geometry.Pose3D
import com.navassist.navcore.geometry.Vec2
import com.navassist.navcore.state.NavigationCommand
import kotlin.math.abs

/**
 * Turns the user to look at a door's plate squarely, and holds them there while it is read.
 *
 * Walking along a corridor, a plate on its side wall is in view only at a grazing angle: too steep
 * to read, or read once where depth has nothing to place it by. Two doors are worth stopping for:
 *  - a glimpse: the destination's plate was read, but not placed (SemanticHintStore.glimpse);
 *  - an expected door: nothing was read here, but the numbering puts the destination on this wall.
 *
 * Every look is bounded, and an expected door once looked at is not looked at again for a while, so
 * a wrong guess costs a few seconds and never a loop. Only ever turns or holds: always safe.
 */
class DoorInspector(private val config: NavigationConfig) {

    /** What to do now, and whether the glimpse being looked at has had its chance. */
    data class Step(val command: NavigationCommand?, val glimpseSpent: Boolean = false)

    private class Look(var at: Vec2, val sinceMillis: Long, val expected: Boolean) {
        var faced = false
    }

    private var look: Look? = null
    private val lookedAt = ArrayList<Pair<Vec2, Long>>()

    /** The user has been turned to face a door and is being held there. */
    val facing: Boolean get() = look?.faced == true

    fun reset() {
        look = null
        lookedAt.clear()
    }

    /**
     * @param glimpse where the destination's plate is guessed to be, having been read without a place.
     * @param expected where the numbering puts the destination's plate, when nothing has been read there.
     */
    fun step(pose: Pose3D, nowMillis: Long, glimpse: Vec2?, expected: Vec2?): Step {
        val here = pose.position2D
        var current = look
        // A reading beats an expectation, and gets its own full time.
        if (current != null && current.expected && glimpse != null) {
            current = Look(glimpse, nowMillis, expected = false)
        }
        // The glimpse was placed, or aged out: the look is over.
        if (current != null && !current.expected && glimpse == null) current = null
        if (current == null) {
            current = when {
                glimpse != null && glimpse.distanceTo(here) <= config.glimpseFaceMeters -> Look(glimpse, nowMillis, expected = false)
                glimpse == null && expected != null && expected.distanceTo(here) <= config.expectedDoorLookMeters && !lookedNear(expected, nowMillis) ->
                    Look(expected, nowMillis, expected = true)
                else -> null
            }
        }
        look = current
        if (current == null) return IDLE

        if (nowMillis - current.sinceMillis > config.doorLookMillis) {
            look = null
            if (current.expected) lookedAt += current.at to nowMillis
            return Step(null, glimpseSpent = !current.expected)
        }
        // Each new reading re-aims the glimpse along its own bearing: follow it.
        if (!current.expected && glimpse != null) current.at = glimpse
        val error = GeometryUtils.angleDifference(pose.yawRadians, (current.at - here).yawRadians())
        val tolerance = GeometryUtils.degreesToRadians(config.doorLookToleranceDegrees)
        // Once facing it, small changes of aim are left to the scan's own sweep.
        if (abs(error) > if (current.faced) tolerance * REAIM_FACTOR else tolerance) {
            return Step(if (error > 0f) NavigationCommand.TURN_RIGHT else NavigationCommand.TURN_LEFT)
        }
        current.faced = true
        return Step(NavigationCommand.SCAN)
    }

    private fun lookedNear(at: Vec2, nowMillis: Long): Boolean {
        lookedAt.removeAll { nowMillis - it.second > config.expectedDoorMemoryMillis }
        return lookedAt.any { it.first.distanceTo(at) <= config.expectedDoorSpentRadiusMeters }
    }

    private companion object {
        val IDLE = Step(null)
        const val REAIM_FACTOR = 3f
    }
}
