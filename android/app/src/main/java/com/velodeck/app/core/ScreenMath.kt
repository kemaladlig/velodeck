package com.velodeck.app.core

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sqrt

data class PointerDeltaResult(
    val dx: Float,
    val dy: Float,
    val speedDpPerSec: Float
)

data class ViewportMetrics(
    val boxW: Float,
    val boxH: Float,
    val fitW: Float,
    val fitH: Float,
    val baseLeft: Float,
    val baseTop: Float
)

/** Pure coordinate, zoom/pan clamping, and DPI-normalized delta helpers for Remote Desktop. */
object ScreenMath {

    fun computeViewport(
        boxW: Float,
        boxH: Float,
        imgW: Int,
        imgH: Int
    ): ViewportMetrics {
        val safeBoxW = boxW.coerceAtLeast(1f)
        val safeBoxH = boxH.coerceAtLeast(1f)
        val safeImgW = imgW.coerceAtLeast(1).toFloat()
        val safeImgH = imgH.coerceAtLeast(1).toFloat()
        val imgAspect = safeImgW / safeImgH
        val boxAspect = safeBoxW / safeBoxH
        val fitW = if (boxAspect > imgAspect) safeBoxH * imgAspect else safeBoxW
        val fitH = if (boxAspect > imgAspect) safeBoxH else safeBoxW / imgAspect
        val baseLeft = (safeBoxW - fitW) / 2f
        val baseTop = (safeBoxH - fitH) / 2f
        return ViewportMetrics(safeBoxW, safeBoxH, fitW, fitH, baseLeft, baseTop)
    }

    fun screenToNormalized(
        sx: Float,
        sy: Float,
        vp: ViewportMetrics,
        zoom: Float,
        panX: Float,
        panY: Float
    ): Pair<Float, Float> {
        val z = zoom.coerceAtLeast(1f)
        val cx = vp.boxW / 2f
        val cy = vp.boxH / 2f
        val unscaledX = ((sx - panX) - cx) / z + cx
        val unscaledY = ((sy - panY) - cy) / z + cy
        val nx = ((unscaledX - vp.baseLeft) / vp.fitW.coerceAtLeast(1f)).coerceIn(0f, 1f)
        val ny = ((unscaledY - vp.baseTop) / vp.fitH.coerceAtLeast(1f)).coerceIn(0f, 1f)
        return nx to ny
    }

    fun normalizedToScreen(
        nx: Float,
        ny: Float,
        vp: ViewportMetrics,
        zoom: Float,
        panX: Float,
        panY: Float
    ): Pair<Float, Float> {
        val z = zoom.coerceAtLeast(1f)
        val baseX = vp.baseLeft + nx.coerceIn(0f, 1f) * vp.fitW
        val baseY = vp.baseTop + ny.coerceIn(0f, 1f) * vp.fitH
        val cx = vp.boxW / 2f
        val cy = vp.boxH / 2f
        val sx = (baseX - cx) * z + cx + panX
        val sy = (baseY - cy) * z + cy + panY
        return sx to sy
    }

    fun clampPan(
        panX: Float,
        panY: Float,
        vp: ViewportMetrics,
        zoom: Float
    ): Pair<Float, Float> {
        if (zoom <= 1.02f) return 0f to 0f
        val maxPanX = max(0f, (vp.fitW * zoom - vp.boxW) / 2f)
        val maxPanY = max(0f, (vp.fitH * zoom - vp.boxH) / 2f)
        return panX.coerceIn(-maxPanX, maxPanX) to panY.coerceIn(-maxPanY, maxPanY)
    }

    fun zoomPanAroundCentroid(
        panX: Float,
        panY: Float,
        centroidX: Float,
        centroidY: Float,
        panDeltaX: Float,
        panDeltaY: Float,
        zoomRatio: Float,
        zoom: Float,
        vp: ViewportMetrics
    ): Pair<Float, Float> {
        val ratio = zoomRatio.coerceAtLeast(0.01f)
        val cx = vp.boxW / 2f
        val cy = vp.boxH / 2f
        val nextX = (centroidX - cx) * (1f - ratio) + panX * ratio + panDeltaX
        val nextY = (centroidY - cy) * (1f - ratio) + panY * ratio + panDeltaY
        return clampPan(nextX, nextY, vp, zoom)
    }

    fun panToCenterCursor(
        nx: Float,
        ny: Float,
        vp: ViewportMetrics,
        zoom: Float
    ): Pair<Float, Float> {
        if (zoom <= 1.02f) return 0f to 0f
        val baseX = vp.baseLeft + nx.coerceIn(0f, 1f) * vp.fitW
        val baseY = vp.baseTop + ny.coerceIn(0f, 1f) * vp.fitH
        val cx = vp.boxW / 2f
        val cy = vp.boxH / 2f
        return clampPan(-(baseX - cx) * zoom, -(baseY - cy) * zoom, vp, zoom)
    }

    fun scaleRelativeDelta(
        dxPx: Float,
        dyPx: Float,
        density: Float,
        zoom: Float,
        precisionMode: Boolean = false
    ): Pair<Float, Float> {
        val precisionScale = if (precisionMode) 0.45f else 1f
        val factor = (2.2f / density.coerceIn(0.75f, 5f)) /
            sqrt(zoom.coerceIn(1f, 4f)) * precisionScale
        return (dxPx * factor) to (dyPx * factor)
    }

    /**
     * Time-normalized pointer curve computed in dp/sec so 60Hz, 120Hz, and
     * coalesced touch batches produce identical acceleration without spikes.
     */
    fun scaleTouchDelta(
        dxPx: Float,
        dyPx: Float,
        dtSec: Float,
        density: Float,
        zoom: Float = 1f,
        acceleration: Boolean = true,
        precisionMode: Boolean = false,
        prevSpeedDpPerSec: Float = 0f
    ): PointerDeltaResult {
        if (dxPx.isNaN() || dyPx.isNaN()) {
            return PointerDeltaResult(0f, 0f, prevSpeedDpPerSec)
        }
        val d = density.coerceIn(0.75f, 5f)
        val dxDp = dxPx / d
        val dyDp = dyPx / d
        val safeDt = dtSec.coerceIn(0.002f, 0.050f)
        val distDp = hypot(dxDp, dyDp)
        val instSpeed = distDp / safeDt
        val alpha = 1f - exp(-safeDt / 0.020f)
        val smoothSpeed = if (prevSpeedDpPerSec <= 0f) {
            instSpeed
        } else {
            prevSpeedDpPerSec + (instSpeed - prevSpeedDpPerSec) * alpha
        }

        val gain = when {
            precisionMode -> 0.45f
            !acceleration -> 1.0f
            smoothSpeed < 90f -> 0.55f + (smoothSpeed / 90f) * 0.40f
            smoothSpeed < 350f -> 0.95f + ((smoothSpeed - 90f) / 260f) * 0.60f
            else -> 1.55f + minOf(((smoothSpeed - 350f) / 900f) * 0.80f, 0.80f)
        }
        val baseScale = 2.4f / sqrt(zoom.coerceIn(1f, 4f))
        val factor = baseScale * gain
        return PointerDeltaResult(dxDp * factor, dyDp * factor, smoothSpeed)
    }

    /**
     * Smooth two-finger scroll acceleration normalized by screen density:
     * gentle small-line precision for slow drags and brisk scrolling on fast swipes.
     */
    fun applyScrollCurve(deltaPx: Float, density: Float): Float {
        if (deltaPx.isNaN()) return 0f
        val dScale = density.coerceIn(0.75f, 5f)
        val norm = deltaPx / dScale
        val mag = abs(norm)
        val gain = when {
            mag < 2.5f -> 0.042f
            mag < 12f -> 0.055f + ((mag - 2.5f) / 9.5f) * 0.035f
            else -> 0.090f + minOf((mag - 12f) * 0.002f, 0.05f)
        }
        return (norm * gain).coerceIn(-6f, 6f)
    }

    /**
     * Frame-rate independent easing of the drawn cursor toward the latest PC-reported position.
     * Hides Wi-Fi jitter between ~120 Hz cursor packets; large jumps (monitor switch, teleport)
     * snap instantly instead of gliding across the screen.
     */
    fun smoothCursor(
        current: Float,
        target: Float,
        dtSec: Float,
        tauSec: Float = 0.014f,
        snapDistance: Float = 0.2f
    ): Float {
        if (abs(target - current) >= snapDistance) return target
        val alpha = 1f - exp(-dtSec.coerceIn(0f, 0.1f) / tauSec.coerceAtLeast(1e-4f))
        val next = current + (target - current) * alpha
        return if (abs(target - next) < 1e-4f) target else next
    }
}
