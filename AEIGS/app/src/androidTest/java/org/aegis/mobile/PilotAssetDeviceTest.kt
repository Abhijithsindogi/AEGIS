package org.aegis.mobile

import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.security.MessageDigest

/** On-device checks against the packaged pilot cells, executed on the connected phone. */
class PilotAssetDeviceTest {
    private val assets = InstrumentationRegistry.getInstrumentation().targetContext.assets

    @Test fun bundledPackageLoadsAndRoutesOnDevice() {
        val manifest = JSONObject(assets.open("pilot/manifest.json").use { it.readBytes() }.toString(Charsets.UTF_8))
        assertEquals(1, manifest.getInt("version"))
        assertEquals("EPSG:4326", manifest.getString("crs"))
        assertTrue(manifest.getString("observed").isNotBlank())
        val catalog = manifest.getJSONObject("cells")
        assertTrue("pilot package must contain cells", catalog.length() > 0)

        var checked = 0
        var populated = 0
        var routeRegion: Region? = null
        var routeId = ""
        for (id in catalog.keys().asSequence().sorted().take(60)) {
            val entry = catalog.getJSONArray(id)
            val digest = entry.getString(0)
            val size = entry.getInt(1)
            val bytes = assets.open("pilot/$digest.bin").use { it.readBytes() }
            assertEquals("declared size for $id", size, bytes.size)
            assertEquals("content hash for $id", digest,
                MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) })
            val region = Region().apply { add(bytes) }
            checked++
            if (region.nodes.isNotEmpty()) populated++
            if (routeRegion == null && region.roads.any { (it.mask and 3) == 3 }) {
                routeRegion = region
                routeId = id
            }
        }
        assertTrue("expected to verify multiple cells", checked >= 10)
        assertTrue("expected populated cells in the sample", populated >= 10)

        // Load one real cell and route along an actual two-way edge from the packaged graph.
        assertNotNull("no sampled cell contained a two-way segment", routeRegion)
        val region = routeRegion!!
        region.cells.addAll(region.nodes.values.map { it.cell }.toSet())
        val edge = region.traversable().firstOrNull { (it.mask and 3) == 3 }
        assertNotNull("no two-way segment in $routeId", edge)
        val e = edge!!
        val journey = route(region.nodes, region.traversable(),
            region.nodes.getValue(e.a), region.nodes.getValue(e.b), false, Mode.SHORTEST)
        assertNotNull("adjacent packaged nodes must route on device", journey)
        assertTrue(journey!!.metres > 0)
    }
}
