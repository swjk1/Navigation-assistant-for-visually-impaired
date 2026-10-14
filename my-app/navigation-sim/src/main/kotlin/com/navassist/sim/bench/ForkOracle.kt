package com.navassist.sim.bench

import com.navassist.navcore.strategy.CandidatePlanner
import com.navassist.sim.Outcome
import com.navassist.sim.SimSettings
import com.navassist.sim.Simulation
import kotlin.math.hypot

/**
 * The fork oracle: the ceiling for *choosing* among the options a candidate planner offers.
 *
 * At each decision in turn, every option is tried: the trip is replayed up to the decision (the
 * simulator is deterministic, so the prefix replays exactly), the option is forced, the noise
 * streams are reseeded, and the base policy finishes the run - [continuations] times per option.
 * The option with the lowest mean cost (seconds to a successful arrival, or the time limit plus
 * [ForkData.FAIL_PENALTY_SECONDS] for a failure) is kept, and the real run - on its original noise -
 * carries on to the next decision. Choosing on fresh noise, not the run's own, matters: an oracle
 * that sees the run's own outcome picks whichever option got lucky sensing, which no scorer could.
 *
 * Greedy one-step lookahead with the base policy after it (a rollout policy): a lower bound on the
 * true optimum, and the best a scorer of these same options can expect to reach. Evaluation only.
 *
 * ORACLE_K=0 gives the clairvoyant version (each option judged by the run's own outcome), for
 * reference only.
 */
object ForkOracle {

    /** Decisions it optimises per run; the base policy decides the rest. */
    val maxDecisions: Int = System.getenv("ORACLE_DECISIONS")?.toInt() ?: 10

    /** Fresh-noise continuations per option; 0 = clairvoyant. */
    val continuations: Int = System.getenv("ORACLE_K")?.toInt() ?: 3

    fun runOne(p: Benchmark.Prepared, seed: Long, configure: (SimSettings) -> SimSettings): RunRecord {
        val forced = LinkedHashMap<Int, Int>()
        var real = realRun(p, seed, configure, forced)
        var k = 0
        while (k < maxDecisions && k < real.options.size) {
            val policyPick = real.picks[k]
            // Candidates by index, then exploring (-1).
            val options = (0 until real.options[k]).toList() + listOf(-1)
            var bestOption = policyPick
            var bestCost = Double.MAX_VALUE
            for (o in options) {
                val c = if (continuations == 0) {
                    if (o == policyPick) cost(p, real.record) else cost(p, realRun(p, seed, configure, forced + (k to o)).record)
                } else {
                    (1..continuations).map { j -> evaluate(p, seed, configure, forced, k, o, seed * 1_000_003 + k * 101L + j * 7L + 13) }.average()
                }
                // Ties go to the policy's own choice.
                if (c < bestCost - 1e-6 || (o == policyPick && c <= bestCost + 1e-6)) {
                    bestCost = c
                    bestOption = o
                }
            }
            forced[k] = bestOption
            if (bestOption != policyPick) real = realRun(p, seed, configure, forced)
            k++
        }
        return real.record
    }

    private class Real(val record: RunRecord, val options: List<Int>, val picks: List<Int>)

    /** The run on its own noise with [forced] choices: its record, each decision's candidate count and pick. */
    private fun realRun(p: Benchmark.Prepared, seed: Long, configure: (SimSettings) -> SimSettings, forced: Map<Int, Int>): Real {
        val options = ArrayList<Int>()
        val picks = ArrayList<Int>()
        val record = Benchmark.runOne(p, seed, { s ->
            val base = configure(s)
            val factory = base.longTermPlanner ?: error("the fork oracle needs a design with a candidate planner")
            base.copy(longTermPlanner = {
                val planner = factory() as? CandidatePlanner ?: error("the fork oracle needs a CandidatePlanner")
                planner.forcedChoices = forced
                planner.onDecision = { _, _, candidates, _, pick ->
                    options += candidates.size
                    picks += pick
                }
                planner
            })
        })
        return Real(record, options, picks)
    }

    /** Cost of one continuation: [forced] up to decision [at], option [option] there, noise reseeded with [noiseSeed]. */
    private fun evaluate(
        p: Benchmark.Prepared, seed: Long, configure: (SimSettings) -> SimSettings,
        forced: Map<Int, Int>, at: Int, option: Int, noiseSeed: Long,
    ): Double {
        val settings = HypothesisTruth.withTruth(
            configure(
                SimSettings(
                    p.episode.scene(), p.episode.start, target = p.episode.target, maxSeconds = p.maxSeconds, seed = seed,
                    building = p.episode.multiFloor, startFloor = p.episode.startFloor,
                ),
            ),
            p.episode,
        )
        val sim = Simulation(settings)
        val planner = sim.engine.longTermPlanner as? CandidatePlanner ?: error("the fork oracle needs a CandidatePlanner")
        planner.forcedChoices = forced
        planner.forceAt = at
        planner.forceOption = option
        planner.afterForce = { sim.reseedNoise(noiseSeed) }
        val result = sim.run()
        val miss = p.goals.minOf { (x, y) -> hypot(result.finalBody.x - x, result.finalBody.y - y) }
        val success = result.outcome == Outcome.ARRIVED && miss <= Benchmark.SUCCESS_RADIUS && result.finalFloor == p.episode.goalFloor
        return if (success) result.seconds else p.maxSeconds + ForkData.FAIL_PENALTY_SECONDS
    }

    private fun cost(p: Benchmark.Prepared, r: RunRecord): Double =
        if (r.success) r.seconds else p.maxSeconds + ForkData.FAIL_PENALTY_SECONDS
}
