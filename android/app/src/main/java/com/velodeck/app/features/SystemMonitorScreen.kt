package com.velodeck.app.features

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.velodeck.app.core.ConnectionClient
import com.velodeck.app.ui.components.VeloBackdrop
import com.velodeck.app.ui.components.VeloGlassCard
import com.velodeck.app.ui.components.VeloScreenHeader
import com.velodeck.app.ui.components.VeloSectionLabel
import com.velodeck.app.ui.theme.VeloColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun SystemMonitorScreen(
    client: ConnectionClient,
    onBack: () -> Unit
) {
    val stats by client.systemStats.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        while (isActive) {
            client.requestSystemStats()
            delay(1200)
        }
    }

    VeloBackdrop(accent = VeloColors.Emerald) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical))
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            VeloScreenHeader(
                title = "System Monitor",
                subtitle = "Live PC hardware & network status",
                onBack = onBack
            )

            val s = stats
            if (s == null) {
                VeloGlassCard(cornerRadius = 18.dp) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Loading PC system data...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = VeloColors.TextPrimary
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    MetricGaugeCard(
                        title = "CPU",
                        valueText = "${s.cpuPct.roundToInt()}%",
                        subText = "${s.cpuMhz} MHz • ${s.cpuCores} cores",
                        fraction = (s.cpuPct / 100f).coerceIn(0f, 1f),
                        accent = VeloColors.Cyan,
                        modifier = Modifier.weight(1f)
                    )
                    MetricGaugeCard(
                        title = "RAM",
                        valueText = "${s.ramPct.roundToInt()}%",
                        subText = String.format(Locale.US, "%.1f / %.1f GB", s.ramUsedGb, s.ramTotalGb),
                        fraction = (s.ramPct / 100f).coerceIn(0f, 1f),
                        accent = VeloColors.Emerald,
                        modifier = Modifier.weight(1f)
                    )
                }

                val gpu = s.gpu
                if (gpu != null) {
                    VeloGlassCard(accent = VeloColors.Amber, cornerRadius = 18.dp) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = gpu.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = VeloColors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "${gpu.tempC.roundToInt()}°C",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (gpu.tempC >= 80f) VeloColors.Crimson else VeloColors.Amber
                                )
                            }
                            LinearProgressIndicator(
                                progress = { (gpu.utilPct / 100f).coerceIn(0f, 1f) },
                                color = VeloColors.Amber,
                                trackColor = VeloColors.Elevated,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(999.dp))
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "GPU Usage: %${gpu.utilPct.roundToInt()}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = VeloColors.TextSecondary,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = String.format(
                                        Locale.US,
                                        "VRAM: %.1f / %.1f GB",
                                        gpu.vramUsedMb / 1024f,
                                        gpu.vramTotalMb / 1024f
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = VeloColors.TextSecondary,
                                    modifier = Modifier.weight(1f),
                                    textAlign = TextAlign.End,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                VeloGlassCard(accent = VeloColors.Cobalt, cornerRadius = 18.dp) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "System Disk",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = VeloColors.TextPrimary
                            )
                            Text(
                                text = String.format(Locale.US, "%.0f / %.0f GB (%%%d)", s.diskUsedGb, s.diskTotalGb, s.diskPct.roundToInt()),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = VeloColors.TextPrimary,
                                modifier = Modifier.weight(1f),
                                textAlign = TextAlign.End,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        LinearProgressIndicator(
                            progress = { (s.diskPct / 100f).coerceIn(0f, 1f) },
                            color = VeloColors.Cyan,
                            trackColor = VeloColors.Elevated,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(999.dp))
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = String.format(Locale.US, "Network: ↓ %.1f Mbps  •  ↑ %.1f Mbps", s.downMbps, s.upMbps),
                                style = MaterialTheme.typography.bodySmall,
                                color = VeloColors.Cyan,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "Uptime: ${formatUptime(s.uptimeSec)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = VeloColors.TextSecondary,
                                modifier = Modifier.padding(start = 8.dp),
                                maxLines = 1
                            )
                        }
                    }
                }

                if (s.topProcesses.isNotEmpty()) {
                    VeloSectionLabel("Top Memory Processes")
                    VeloGlassCard(cornerRadius = 18.dp) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            s.topProcesses.forEach { proc ->
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = VeloColors.Elevated,
                                    border = BorderStroke(1.dp, VeloColors.Border)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 9.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = proc.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = VeloColors.TextPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(
                                            text = String.format(Locale.US, "%.0f MB", proc.ramMb),
                                            style = MaterialTheme.typography.labelLarge,
                                            color = VeloColors.Emerald
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun MetricGaugeCard(
    title: String,
    valueText: String,
    subText: String,
    fraction: Float,
    accent: Color,
    modifier: Modifier = Modifier
) {
    VeloGlassCard(accent = accent, cornerRadius = 18.dp, modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = VeloColors.TextPrimary)
                Text(valueText, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = accent)
            }
            LinearProgressIndicator(
                progress = { fraction },
                color = accent,
                trackColor = VeloColors.Elevated,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(999.dp))
            )
            Text(subText, style = MaterialTheme.typography.bodySmall, color = VeloColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private fun formatUptime(sec: Long): String {
    val mins = (sec / 60) % 60
    val hours = (sec / 3600) % 24
    val days = sec / 86400
    return when {
        days > 0 -> "${days}d ${hours}h"
        hours > 0 -> "${hours}h ${mins}m"
        else -> "${mins}m"
    }
}
