package com.navassist.sim

import com.navassist.navcore.geometry.Vec2
import com.navassist.navcore.strategy.GoalBelief
import com.navassist.navcore.strategy.GoalBeliefSource
import com.navassist.navcore.strategy.LongTermPlanner
import com.navassist.navcore.strategy.PlannerContext
import com.navassist.navcore.strategy.StrategicSubgoal
import com.navassist.navcore.strategy.WeightedPlace
import com.navassist.sim.bench.BeliefScoring
import com.navassist.sim.bench.Benchmark
import com.navassist.sim.bench.Designs
import com.navassist.sim.bench.ModelUsage
import com.navassist.sim.bench.ModelUsageSource
import com.navassist.sim.perception.PerceptionProfile
import java.io.File
import kotlin.math.abs
import kotlin.math.ln
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Unit tests for Task 3.1 (metrics), 3.2 (ShadowPlanner & belief scoring), and 3.5 (reading-rate modifiers). */
class EvalMetricsAndBeliefTest {

    @Test
    fun `read-half and read-double scale the OCR miss rate by 0_5 and 2`() {
        val e = Benchmark.episodeNamed("px-dev-sf-proc-floor-digit-1001-1-102")
        val base = Designs.named("robot-rig-chest-c1")(SimSettings(e.scene(), e.start, target = e.target))
        val half = Designs.named("robot-rig-chest-c1+read-half")(SimSettings(e.scene(), e.start, target = e.target))
        val dbl = Designs.named("robot-rig-chest-c1+read-double")(SimSettings(e.scene(), e.start, target = e.target))

        assertEquals(0.85f, base.perception.ocrReadRate, 1e-5f)
        assertEquals(0.925f, half.perception.ocrReadRate, 1e-5f)
        assertEquals(0.70f, dbl.perception.ocrReadRate, 1e-5f)
        // Other perception parameters remain untouched.
        assertEquals(base.perception.ocrMisreadRate, half.perception.ocrMisreadRate)
        assertEquals(base.perception.ocrMisreadRate, dbl.perception.ocrMisreadRate)
        assertEquals(base.perception.recall, half.perception.recall)
    }

    @Test
    fun `limit-900 raises maxSeconds to 900 without changing other settings`() {
        val e = Benchmark.episodeNamed("px-dev-sf-proc-floor-digit-1001-1-102")
        val s = Designs.named("robot-rig-chest-c1+limit-900")(SimSettings(e.scene(), e.start, target = e.target, maxSeconds = 200.0))
        assertEquals(900.0, s.maxSeconds, 1e-6)
    }

    @Test
    fun `buildingOf parses proc, mf, and px episode ids into distinct buildings`() {
        assertEquals("proc-tune-proc-floor-digit-1", Benchmark.buildingOf("proc-tune-proc-floor-digit-1-2-104"))
        assertEquals("mf-test-mf-offset-102", Benchmark.buildingOf("mf-test-mf-offset-102-1-f2-305"))
        assertEquals("px-dev-sf-proc-floor-digit-1001", Benchmark.buildingOf("px-dev-sf-proc-floor-digit-1001-1-102"))
        assertEquals("px-dev-mf-mf-floor-digit-1001", Benchmark.buildingOf("px-dev-mf-mf-floor-digit-1001-2-f3-108"))
        assertEquals("px-sealed-sf-hospital-odd-2005", Benchmark.buildingOf("px-sealed-sf-hospital-odd-2005-1-204"))
        assertEquals("px-sealed-mf-tower-mezz-2012", Benchmark.buildingOf("px-sealed-mf-tower-mezz-2012-2-f1-402"))
        // Distinct px-dev-sf buildings stay distinct (60 buildings for 120 episodes).
        val devBuildings = Benchmark.select("px-dev-sf").map { Benchmark.buildingOf(it.id) }.toSet()
        assertEquals(60, devBuildings.size)
        val devMfBuildings = Benchmark.select("px-dev-mf").map { Benchmark.buildingOf(it.id) }.toSet()
        assertEquals(24, devMfBuildings.size)
    }

    @Test
    fun `verified success, verified SPL, 1m success, and model usage round-trip through JSON`() {
        val ep = Benchmark.episodeNamed("px-dev-sf-proc-floor-digit-1001-1-102")
        val prepared = Benchmark.prepare(listOf(ep)).single()

        class MeteredPlanner : LongTermPlanner, ModelUsageSource {
            private var calls = 0
            override fun decide(context: PlannerContext): StrategicSubgoal? {
                calls++
                return null
            }
            override fun modelUsage(): ModelUsage = ModelUsage(
                calls = calls,
                cacheHits = 1,
                failures = 0,
                inputTokens = calls * 100L,
                outputTokens = calls * 20L,
                costUsd = calls * 0.001,
            )
        }

        val record = Benchmark.runOne(prepared, seed = 1L, configure = { s ->
            Designs.named("robot-rig-chest-c1")(s).copy(longTermPlanner = { MeteredPlanner() })
        })
        assertTrue(record.success, "expected B1 to succeed on px-dev-sf-proc-floor-digit-1001-1-102 seed 1")
        assertEquals(true, record.targetReadCorrectly)
        assertEquals(true, record.verifiedSuccess)
        assertEquals(record.spl, record.verifiedSpl)
        assertNotNull(record.finalDistanceMeters)
        assertTrue(record.finalDistanceMeters!! <= Benchmark.SUCCESS_RADIUS)
        assertEquals(record.finalDistanceMeters!! <= 1.0f, record.success1m)
        assertEquals(record.success1m, record.verifiedSuccess1m)
        assertNotNull(record.modelUsage)
        assertTrue(record.modelUsage!!.calls > 0)
        assertTrue(record.modelUsage!!.costUsd > 0.0)

        // JSON write -> read round-trip.
        val tmp = File.createTempFile("bench-metrics-test", ".json")
        try {
            Benchmark.write(tmp, "metrics-test", 1, listOf(prepared), listOf(record), "robot-rig-chest-c1")
            val (name, loaded) = Benchmark.read(tmp)
            assertEquals("metrics-test", name)
            val r = loaded.single()
            assertEquals(record.success, r.success)
            assertEquals(record.verifiedSuccess, r.verifiedSuccess)
            assertEquals(record.verifiedSpl!!, r.verifiedSpl!!, 1e-5f)
            assertEquals(record.targetReadCorrectly, r.targetReadCorrectly)
            assertEquals(record.success1m, r.success1m)
            assertEquals(record.verifiedSuccess1m, r.verifiedSuccess1m)
            assertEquals(record.finalDistanceMeters!!, r.finalDistanceMeters!!, 1e-4f)
            assertEquals(record.modelUsage, r.modelUsage)
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun `verifiedSuccess is false when target plate is never read correctly`() {
        val ep = Benchmark.episodeNamed("px-dev-sf-proc-floor-digit-1001-1-102")
        val prepared = Benchmark.prepare(listOf(ep)).single()
        // 0% OCR read rate: plate is never read at all, so verifiedSuccess must be false.
        val record = Benchmark.runOne(prepared, seed = 1L, configure = { s ->
            val base = Designs.named("robot-rig-chest-c1")(s)
            base.copy(perception = base.perception.copy(ocrReadRate = 0.0f))
        })
        assertEquals(false, record.targetReadCorrectly)
        assertEquals(false, record.verifiedSuccess)
        assertEquals(0f, record.verifiedSpl)
    }

    @Test
    fun `ShadowPlanner leaves B1 run completely unchanged and scores uniform and rnm beliefs`() {
        val ep = Benchmark.episodeNamed("px-dev-sf-proc-floor-digit-1001-1-102")
        val prepared = Benchmark.prepare(listOf(ep)).single()

        val plainB1 = Benchmark.runOne(prepared, seed = 1L, configure = Designs.named("robot-rig-chest-c1"))
        val trace = BeliefScoring.runEpisode(prepared, seed = 1L)
        val shadowB1 = trace.runRecord

        // Exact parity with plain B1.
        assertEquals(plainB1.success, shadowB1.success)
        assertEquals(plainB1.verifiedSuccess, shadowB1.verifiedSuccess)
        assertEquals(plainB1.seconds, shadowB1.seconds, 1e-9)
        assertEquals(plainB1.walked, shadowB1.walked, 1e-6f)
        assertEquals(plainB1.spl, shadowB1.spl, 1e-6f)
        assertEquals(plainB1.finalStatus, shadowB1.finalStatus)
        assertEquals(plainB1.collisions, shadowB1.collisions)

        // Samples recorded on both plate reads and 10 m walk intervals.
        assertTrue(trace.samples.any { it.trigger == "plate_read" }, "expected plate_read samples")
        assertTrue(trace.samples.any { it.trigger == "walk_10m" }, "expected walk_10m samples")
        for (s in trace.samples) {
            val u = s.scores.getValue("uniform")
            val rnm = s.scores.getValue("rnm")
            assertEquals(1.0 / trace.totalCells, u.trueProbability, 1e-9)
            assertEquals((trace.totalCells + 1.0) / 2.0, u.rank, 1e-9)
            assertEquals(ln(maxOf(u.trueProbability, BeliefScoring.PROBABILITY_FLOOR)), u.logScore, 1e-9)
            assertTrue(rnm.logScore >= ln(BeliefScoring.PROBABILITY_FLOOR) - 1e-9)
            assertTrue(rnm.rank in 1.0..trace.totalCells.toDouble())
        }
    }

    @Test
    fun `BeliefScoring grid rewards accurate belief over uniform and penalizes wrong out-of-bounds belief`() {
        val ep = Benchmark.episodeNamed("px-dev-sf-proc-floor-digit-1001-1-102")
        val prepared = Benchmark.prepare(listOf(ep)).single()
        val grid = BeliefScoring.Grid.fromPrepared(prepared)
        val (gx, gy) = prepared.goals.first()
        val identity = { v: Vec2 -> v.x to v.z }

        val uniform = grid.score(GoalBelief(emptyList(), 1f), 0, "1", null, identity)
        val sharpRight = grid.score(
            GoalBelief(listOf(WeightedPlace(Vec2(gx, gy), null, 0.9f)), 0.1f),
            0, "1", null, identity,
        )
        val sharpOutOfBounds = grid.score(
            GoalBelief(listOf(WeightedPlace(Vec2(9999f, 9999f), null, 0.99f)), 0.01f),
            0, "1", null, identity,
        )

        assertTrue(sharpRight.logScore > uniform.logScore)
        assertEquals(1.0, sharpRight.rank, 1e-9)
        assertTrue(sharpOutOfBounds.logScore < uniform.logScore)
        assertTrue(sharpOutOfBounds.elsewhereMass > 0.99)
        assertTrue(sharpOutOfBounds.rank > 1.0)
        assertTrue(abs(sharpOutOfBounds.flooredProbability - maxOf(sharpOutOfBounds.trueProbability, 0.001)) < 1e-12)
    }
}
