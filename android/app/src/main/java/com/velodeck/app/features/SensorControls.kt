package com.velodeck.app.features

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.velodeck.app.core.SensorCapability
import com.velodeck.app.core.SteeringSensor
import com.velodeck.app.core.SteeringSensorSource
import com.velodeck.app.ui.theme.VeloColors
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Shared selectable sensor picker with live angle/output test bar used by both
 * RaceWheel settings and Xbox Gamepad motion settings.
 */
@Composable
fun SensorSourcePicker(
    selected: SteeringSensorSource,
    capabilities: List<SensorCapability>,
    sensor: SteeringSensor,
    onSelect: (SteeringSensorSource) -> Unit,
    showLiveMeter: Boolean = true
) {
    val activeLabel by sensor.activeSensorLabel.collectAsStateWithLifecycle()
    val rawDeg by sensor.rawRelativeDeg.collectAsStateWithLifecycle()
    val liveSteer by sensor.steerValue.collectAsStateWithLifecycle()

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = "Phone Steering Sensor",
            style = MaterialTheme.typography.labelLarge,
            color = VeloColors.TextSecondary
        )

        if (showLiveMeter) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = VeloColors.Canvas,
                border = BorderStroke(1.dp, VeloColors.BorderStrong),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = activeLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = VeloColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = String.format(
                                Locale.US,
                                "%+.1f°  •  %%%d",
                                rawDeg,
                                (liveSteer * 100f).roundToInt()
                            ),
                            style = MaterialTheme.typography.labelLarge,
                            color = VeloColors.Cyan
                        )
                    }
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                    ) {
                        val h = size.height
                        val w = size.width
                        val cx = w / 2f
                        drawRoundRect(
                            color = Color(0x18FFFFFF),
                            cornerRadius = CornerRadius(h / 2f, h / 2f)
                        )
                        val clamped = liveSteer.coerceIn(-1f, 1f)
                        val barW = abs(clamped) * (w / 2f)
                        val left = if (clamped >= 0f) cx else cx - barW
                        if (barW > 1f) {
                            drawRoundRect(
                                color = if (abs(clamped) >= 0.92f) VeloColors.Amber else VeloColors.Cyan,
                                topLeft = Offset(left, 0f),
                                size = Size(barW, h),
                                cornerRadius = CornerRadius(h / 2f, h / 2f)
                            )
                        }
                        drawLine(
                            color = Color(0x66FFFFFF),
                            start = Offset(cx, 0f),
                            end = Offset(cx, h),
                            strokeWidth = 1.5.dp.toPx()
                        )
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            capabilities.chunked(2).forEach { pair ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    pair.forEach { cap ->
                        val active = selected == cap.source
                        val enabled = cap.available
                        Surface(
                            onClick = { if (enabled) onSelect(cap.source) },
                            enabled = enabled,
                            shape = RoundedCornerShape(12.dp),
                            color = when {
                                !enabled -> VeloColors.Canvas.copy(alpha = 0.5f)
                                active -> VeloColors.CyanMuted
                                else -> VeloColors.Elevated
                            },
                            border = BorderStroke(
                                width = 1.dp,
                                color = when {
                                    !enabled -> VeloColors.Border
                                    active -> VeloColors.Cyan
                                    else -> VeloColors.BorderStrong
                                }
                            ),
                            modifier = Modifier.weight(1f)
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = cap.source.shortLabel,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.SemiBold,
                                        color = when {
                                            !enabled -> VeloColors.TextSecondary.copy(alpha = 0.5f)
                                            active -> VeloColors.Cyan
                                            else -> VeloColors.TextPrimary
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    val badge = when {
                                        !enabled -> "N/A"
                                        cap.maxHz > 0 -> "${cap.maxHz}Hz"
                                        else -> "Ready"
                                    }
                                    Text(
                                        text = badge,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = when {
                                            !enabled -> VeloColors.TextSecondary.copy(alpha = 0.45f)
                                            active -> VeloColors.Cyan
                                            else -> VeloColors.Emerald
                                        }
                                    )
                                }
                                Text(
                                    text = cap.source.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (enabled) VeloColors.TextSecondary else VeloColors.TextSecondary.copy(alpha = 0.45f),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    if (pair.size == 1) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        if (selected == SteeringSensorSource.GYROSCOPE) {
            Text(
                text = "Raw gyro has zero tilt lag; tap Center if heading drifts.",
                style = MaterialTheme.typography.bodySmall,
                color = VeloColors.Amber
            )
        }
    }
}
