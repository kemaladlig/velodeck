package com.velodeck.app

import com.velodeck.app.core.ScreenMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenMathTest {

    @Test
    fun smoothCursorEasesSmallMovesAndSnapsLargeJumps() {
        val eased = ScreenMath.smoothCursor(current = 0.5f, target = 0.55f, dtSec = 0.008f)
        assertTrue(eased > 0.5f && eased < 0.55f)
        // Frame-rate independence: two 8 ms steps equal one 16 ms step.
        val twoSteps = ScreenMath.smoothCursor(eased, 0.55f, 0.008f)
        val oneStep = ScreenMath.smoothCursor(0.5f, 0.55f, 0.016f)
        assertEquals(oneStep, twoSteps, 1e-4f)
        assertEquals(0.9f, ScreenMath.smoothCursor(0.1f, 0.9f, 0.008f), 0f)
        assertEquals(0.5f, ScreenMath.smoothCursor(0.5f, 0.55f, 0f), 0f)
    }

    @Test
    fun computeViewportLetterboxes16By9InsidePortraitBox() {
        val vp = ScreenMath.computeViewport(boxW = 1080f, boxH = 2400f, imgW = 1920, imgH = 1080)
        assertEquals(1080f, vp.fitW, 1e-3f)
        assertEquals(607.5f, vp.fitH, 1e-2f)
        assertEquals(0f, vp.baseLeft, 1e-3f)
        assertEquals((2400f - 607.5f) / 2f, vp.baseTop, 1e-2f)
    }

    @Test
    fun screenToNormalizedRoundTripsAtDefaultAndZoomedViewport() {
        val vp = ScreenMath.computeViewport(boxW = 2400f, boxH = 1080f, imgW = 1920, imgH = 1080)
        val nx = 0.27f
        val ny = 0.81f

        val (sx, sy) = ScreenMath.normalizedToScreen(nx, ny, vp, zoom = 2.4f, panX = -180f, panY = 95f)
        val (rnx, rny) = ScreenMath.screenToNormalized(sx, sy, vp, zoom = 2.4f, panX = -180f, panY = 95f)
        assertEquals(nx, rnx, 1e-4f)
        assertEquals(ny, rny, 1e-4f)
    }

    @Test
    fun clampPanKeepsZoomedDesktopWithinBoundsAndResetsAt1x() {
        val vp = ScreenMath.computeViewport(boxW = 1080f, boxH = 2400f, imgW = 1920, imgH = 1080)
        assertEquals(0f to 0f, ScreenMath.clampPan(250f, -300f, vp, zoom = 1.0f))

        // At zoom 2.0: fitW*2 = 2160 > 1080 -> maxPanX = 540, fitH*2 = 1215 < 2400 -> maxPanY = 0
        val (px, py) = ScreenMath.clampPan(999f, 500f, vp, zoom = 2.0f)
        assertEquals(540f, px, 1e-2f)
        assertEquals(0f, py, 1e-2f)
    }

    @Test
    fun scaleRelativeDeltaNormalizesAcrossDensityAndZoom() {
        val (dx1, dy1) = ScreenMath.scaleRelativeDelta(10f, -10f, density = 1.0f, zoom = 1.0f)
        val (dx3, dy3) = ScreenMath.scaleRelativeDelta(10f, -10f, density = 3.0f, zoom = 1.0f)
        val (dxZoom, _) = ScreenMath.scaleRelativeDelta(10f, -10f, density = 3.0f, zoom = 4.0f)
        val (dxPrecise, _) = ScreenMath.scaleRelativeDelta(10f, -10f, density = 3.0f, zoom = 1.0f, precisionMode = true)
        assertTrue(dx1 > dx3)
        assertEquals(-dx3, dy3, 1e-4f)
        assertEquals(dx3 * 0.5f, dxZoom, 1e-4f)
        assertEquals(dx3 * 0.45f, dxPrecise, 1e-4f)
    }

    @Test
    fun zoomPanKeepsPointUnderPinchCentroidStable() {
        val vp = ScreenMath.computeViewport(boxW = 2400f, boxH = 1080f, imgW = 1920, imgH = 1080)
        val centroidX = 860f
        val centroidY = 410f
        val oldPanX = -120f
        val oldPanY = 35f
        val ratio = 1.5f
        val (newPanX, newPanY) = ScreenMath.zoomPanAroundCentroid(
            panX = oldPanX,
            panY = oldPanY,
            centroidX = centroidX,
            centroidY = centroidY,
            panDeltaX = 0f,
            panDeltaY = 0f,
            zoomRatio = ratio,
            zoom = 2f,
            vp = vp
        )
        val oldZoom = 2f / ratio
        val oldPointX = (centroidX - vp.boxW / 2f - oldPanX) / oldZoom + vp.boxW / 2f
        val oldPointY = (centroidY - vp.boxH / 2f - oldPanY) / oldZoom + vp.boxH / 2f
        val newScreenX = (oldPointX - vp.boxW / 2f) * 2f + vp.boxW / 2f + newPanX
        val newScreenY = (oldPointY - vp.boxH / 2f) * 2f + vp.boxH / 2f + newPanY
        assertEquals(centroidX, newScreenX, 1e-3f)
        assertEquals(centroidY, newScreenY, 1e-3f)
    }

    @Test
    fun panToCenterCursorCentersMidpointAndClampsEdges() {
        val vp = ScreenMath.computeViewport(boxW = 2400f, boxH = 1080f, imgW = 1920, imgH = 1080)
        // Center cursor (0.5, 0.5) stays at pan (0, 0)
        val (cxPan, cyPan) = ScreenMath.panToCenterCursor(0.5f, 0.5f, vp, zoom = 2.5f)
        assertEquals(0f, cxPan, 1e-3f)
        assertEquals(0f, cyPan, 1e-3f)

        // Interior point (0.35, 0.35) should land right at screen center (boxW/2, boxH/2)
        val (px, py) = ScreenMath.panToCenterCursor(0.35f, 0.35f, vp, zoom = 2.5f)
        val (sx, sy) = ScreenMath.normalizedToScreen(0.35f, 0.35f, vp, zoom = 2.5f, panX = px, panY = py)
        assertEquals(1200f, sx, 1e-2f)
        assertEquals(540f, sy, 1e-2f)

        // Corner (0.0, 0.0) clamps cleanly so top-left of image never drifts inside black margin
        val (epx, epy) = ScreenMath.panToCenterCursor(0f, 0f, vp, zoom = 2.5f)
        val (esx, esy) = ScreenMath.normalizedToScreen(0f, 0f, vp, zoom = 2.5f, panX = epx, panY = epy)
        assertTrue("Expected top-left X <= baseLeft*zoom margin, got $esx", esx <= 1e-2f + vp.baseLeft * 2.5f)
        assertEquals(0f, esy, 1e-2f)
    }

    @Test
    fun applyScrollCurveScalesSmoothlyAndClamps() {
        val gentle = ScreenMath.applyScrollCurve(2f, density = 2f)
        val brisk = ScreenMath.applyScrollCurve(30f, density = 2f)
        assertTrue(gentle > 0f && brisk > gentle * 10f)
        assertEquals(-gentle, ScreenMath.applyScrollCurve(-2f, density = 2f), 1e-5f)
        assertEquals(6f, ScreenMath.applyScrollCurve(10000f, density = 1f), 1e-5f)
    }

    @Test
    fun scaleTouchDeltaNormalizesSpeedAcrossRefreshRates() {
        // 120 Hz step (4dp in 8ms) vs 60 Hz step (8dp in 16ms) represent the same 500 dp/s velocity.
        val density = 3.0f
        val r120 = ScreenMath.scaleTouchDelta(
            dxPx = 4f * density,
            dyPx = 0f,
            dtSec = 0.008f,
            density = density,
            acceleration = true,
            precisionMode = false,
            prevSpeedDpPerSec = 500f
        )
        val r60 = ScreenMath.scaleTouchDelta(
            dxPx = 8f * density,
            dyPx = 0f,
            dtSec = 0.016f,
            density = density,
            acceleration = true,
            precisionMode = false,
            prevSpeedDpPerSec = 500f
        )
        assertEquals(r120.dx * 2f, r60.dx, 1e-3f)

        // Precision mode uses linear 0.45x without slow attenuation or boost
        val slow = ScreenMath.scaleTouchDelta(
            dxPx = 2f * density,
            dyPx = 0f,
            dtSec = 0.016f,
            density = density,
            acceleration = true,
            precisionMode = true,
            prevSpeedDpPerSec = 0f
        )
        assertEquals(2f * 2.4f * 0.45f, slow.dx, 1e-3f)
        assertEquals(0f, ScreenMath.scaleTouchDelta(Float.NaN, 5f, 0.016f, density).dx, 0f)
    }
}
