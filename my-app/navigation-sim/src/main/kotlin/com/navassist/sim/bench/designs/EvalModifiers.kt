package com.navassist.sim.bench.designs

import com.navassist.sim.SimSettings
import kotlin.math.max

/**
 * Conditions a design is tested under, such as a different plate miss rate.
 * Merged into [com.navassist.sim.bench.Designs.modifiers], so each stacks on any design with "+".
 * Owned by task 3 (projectx/README.md section 5); a name may be registered only once.
 */
object EvalModifiers {
    /** Scales the OCR plate miss rate (1 - ocrReadRate) by [factor], leaving other perception parameters unchanged. */
    fun scaleMissRate(s: SimSettings, factor: Float): SimSettings {
        val miss = ((1f - s.perception.ocrReadRate) * factor).coerceIn(0f, 1f)
        return s.copy(perception = s.perception.copy(ocrReadRate = 1f - miss))
    }

    /** Long time limit (900 s) for computing success-against-time curves from one run (no design reads maxSeconds). */
    const val LONG_LIMIT_SECONDS = 900.0

    val modifiers: Map<String, (SimSettings) -> SimSettings> = mapOf(
        // Plate-reading sensitivity sweep (TASK-3-evaluation.md section 3.5): half and double the 15% miss rate.
        "read-half" to { s -> scaleMissRate(s, 0.5f) },
        "read-double" to { s -> scaleMissRate(s, 2.0f) },
        // Long episode limit for success-vs-time curves from arrival times (section 3.1).
        "limit-900" to { s -> s.copy(maxSeconds = max(s.maxSeconds, LONG_LIMIT_SECONDS)) },
    )
}
