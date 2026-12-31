package com.navassist.sim

import com.navassist.sim.bench.Benchmark
import com.navassist.sim.world.Scene
import com.navassist.sim.world.Sign
import com.navassist.sim.world.SignKind
import kotlin.test.Test
import kotlin.test.assertTrue

/** A door plate hangs on a wall. One that does not cannot be ranged, and no real building has one. */
class PlatesOnWallsTest {

    private fun hasWallBehind(scene: Scene, sign: Sign): Boolean = scene.raycast(
        sign.x + sign.normalX * 0.3f, sign.y, sign.z + sign.normalZ * 0.3f,
        -sign.normalX, 0f, -sign.normalZ, 0.6f, skipGlass = false,
    ) != null

    @Test
    fun `every room plate in every benchmark building hangs on a wall`() {
        val scenes = LinkedHashMap<String, Scene>()
        for (filter in listOf(null, "heldout", "proc", "mf", "px")) for (e in Benchmark.select(filter)) {
            val building = e.multiFloor
            val floors = if (building == null) listOf(e.scene()) else (0 until building.floorCount).map { building.scene(it) }
            for (scene in floors) scenes.putIfAbsent(scene.name, scene)
        }
        assertTrue(scenes.size > 150, "only ${scenes.size} floors checked")
        for (scene in scenes.values) {
            val loose = scene.signs.filter { it.kind == SignKind.ROOM_PLATE && !hasWallBehind(scene, it) }
            assertTrue(loose.isEmpty(), "${scene.name}: ${loose.map { it.text }} hang on nothing")
        }
    }
}
