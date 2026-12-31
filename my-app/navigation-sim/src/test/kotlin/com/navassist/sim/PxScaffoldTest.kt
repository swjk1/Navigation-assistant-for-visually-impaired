package com.navassist.sim

import com.navassist.sim.bench.Benchmark
import com.navassist.sim.bench.Designs
import com.navassist.sim.bench.PxEpisodes
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertTrue

/** What the ProjectX tasks share: the development trips, and one table of design modifiers. */
class PxScaffoldTest {

    @Test
    fun `the development set has the promised size and unique ids`() {
        val single = Benchmark.select("px-dev-sf")
        val multi = Benchmark.select("px-dev-mf")
        assertEquals(120, single.size)
        assertEquals(48, multi.size)
        assertEquals(60, single.map { it.scene().name }.distinct().size)
        assertEquals(24, multi.map { it.multiFloor }.distinct().size)
        assertEquals(PxEpisodes.all.size, PxEpisodes.all.map { it.id }.distinct().size)
        assertEquals(PxEpisodes.all, Benchmark.select("px"))
    }

    @Test
    fun `development trips are left out of the sets that already have results`() {
        for (filter in listOf(null, "heldout", "proc", "mf")) assertTrue(Benchmark.select(filter).none { it.id.startsWith("px") }, "$filter")
    }

    @Test
    fun `every development trip has a route and is worth taking`() {
        for (p in Benchmark.prepare(PxEpisodes.all)) {
            assertTrue(p.shortest > 8f, "${p.episode.id}: only ${p.shortest} m")
            if (p.episode.startFloor == p.episode.goalFloor) {
                val start = p.episode.start
                assertTrue(p.goals.all { (x, y) -> hypot(x - start.x, y - start.y) > 10f }, "${p.episode.id} starts beside its destination")
            }
        }
    }

    @Test
    fun `a modifier name can be registered only once`() {
        val same = mapOf<String, (SimSettings) -> SimSettings>("x" to { s -> s })
        assertFails { Designs.merged(same, same) }
        assertTrue("b4" in Designs.modifiers)
    }
}
