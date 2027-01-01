package com.navassist.navcore.belief

import com.navassist.navcore.geometry.GeometryUtils
import com.navassist.navcore.geometry.Pose3D
import com.navassist.navcore.geometry.Vec2
import kotlin.math.abs
import kotlin.math.cos

/** One moment the camera could have read a plate: where from, facing where, on which floor. */
data class Look(val position: Vec2, val yawRadians: Float, val floor: String?)

/** How well plates are read, as published for the detector and camera; assumptions, never ground truth. */
data class ReadingModel(
    /** Chance one look reads a plate it could read. */
    val readRate: Float = 0.8f,
    /** A 15 cm plate stays legible to about this far with a 500-pixel focal length. */
    val rangeMeters: Float = 4.5f,
    val halfFieldOfViewDegrees: Float = 24f,
    /** A plate turned further away than this cosine is too steep to read. */
    val minFacingCosine: Float = 0.3f,
    /** Chance a reading has a wrong character. */
    val misreadRate: Float = 0.08f,
)

/**
 * What the camera has had the chance to read this trip. Walking past a door is not the same as
 * having seen its plate, and this is what tells the two apart.
 */
class LookMap(private val intervalMillis: Long = 1_000, private val capacity: Int = 900) {
    private val looks = ArrayList<Look>()
    private var lastMillis = Long.MIN_VALUE / 2

    val all: List<Look> get() = looks

    fun reset() {
        looks.clear()
        lastMillis = Long.MIN_VALUE / 2
    }

    fun note(pose: Pose3D, floor: String?, nowMillis: Long) {
        if (nowMillis - lastMillis < intervalMillis) return
        lastMillis = nowMillis
        if (looks.size >= capacity) looks.removeAt(0)
        looks += Look(pose.position2D, pose.yawRadians, floor)
    }

    /** The unnamed floor turned out to be [label]. */
    fun nameFloor(label: String) {
        for (i in looks.indices) if (looks[i].floor == null) looks[i] = looks[i].copy(floor = label)
    }

    companion object {
        /**
         * The chance that every one of [looks] on [floor] would have missed a plate at [place] facing
         * [normal] (out of its wall); with no normal, any side it was seen from counts.
         */
        fun missChance(looks: List<Look>, floor: String?, place: Vec2, normal: Vec2?, model: ReadingModel): Float {
            val cosView = cos(GeometryUtils.degreesToRadians(model.halfFieldOfViewDegrees))
            var miss = 1f
            for (look in looks) {
                if (look.floor != floor) continue
                val to = place - look.position
                val range = to.length()
                if (range > model.rangeMeters || range < MIN_RANGE_METERS) continue
                val towards = to * (1f / range)
                if (towards.dot(Vec2.fromYaw(look.yawRadians)) < cosView) continue
                if (normal != null && -towards.dot(normal) < model.minFacingCosine) continue
                miss *= 1f - model.readRate
                if (miss < FLOOR) return FLOOR
            }
            return miss
        }

        private const val MIN_RANGE_METERS = 0.3f
        /** Looks at one plate are not fully independent: never let them rule a place out. */
        private const val FLOOR = 0.01f
    }
}
