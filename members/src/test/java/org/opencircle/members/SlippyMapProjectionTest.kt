package org.opencircle.members

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SlippyMapProjectionTest {
    @Test
    fun computeViewport_picksHigherZoomForShortRouteThanLongRoute() {
        val shortCoords = listOf(48.1351 to 11.5820, 48.1380 to 11.5840)
        val longCoords = listOf(48.1351 to 11.5820, 48.3500 to 11.8200)

        val shortVp = SlippyMapProjection.computeViewport(
            coords = shortCoords,
            widthPx = 900f,
            heightPx = 360f,
            tilePx = 500f,
            padX = 60f,
            padY = 50f
        )
        val longVp = SlippyMapProjection.computeViewport(
            coords = longCoords,
            widthPx = 900f,
            heightPx = 360f,
            tilePx = 500f,
            padX = 60f,
            padY = 50f
        )

        assertTrue("Short route zoom (${shortVp.zoom}) should be > long route zoom (${longVp.zoom})", shortVp.zoom > longVp.zoom)
        assertTrue(shortVp.tiles.isNotEmpty() && shortVp.tiles.size <= 16)
        assertTrue(longVp.tiles.isNotEmpty() && longVp.tiles.size <= 16)
    }

    @Test
    fun computeViewport_projectsAllRoutePointsInsideViewportBounds() {
        val coords = listOf(
            48.1351 to 11.5820,
            48.1440 to 11.5760,
            48.1502 to 11.5685
        )
        val width = 800f
        val height = 350f
        val vp = SlippyMapProjection.computeViewport(
            coords = coords,
            widthPx = width,
            heightPx = height,
            tilePx = 450f,
            padX = 50f,
            padY = 40f
        )
        for ((lat, lon) in coords) {
            val x = SlippyMapProjection.lonToWorldX(lon, vp.zoom, vp.tilePx) - vp.originX
            val y = SlippyMapProjection.latToWorldY(lat, vp.zoom, vp.tilePx) - vp.originY
            assertTrue("x=$x should be inside [0, $width]", x in 0.0..width.toDouble())
            assertTrue("y=$y should be inside [0, $height]", y in 0.0..height.toDouble())
        }
    }

    @Test
    fun latToWorldY_clampsPolesCleanly() {
        val north = SlippyMapProjection.latToWorldY(90.0, 12, 256f)
        val south = SlippyMapProjection.latToWorldY(-90.0, 12, 256f)
        assertTrue(north.isFinite() && south.isFinite())
        assertTrue(south > north)
        assertEquals(0.0, SlippyMapProjection.lonToWorldX(-180.0, 12, 256f), 0.001)
    }
}
