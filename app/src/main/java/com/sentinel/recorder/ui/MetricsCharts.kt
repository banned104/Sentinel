package com.sentinel.recorder.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sentinel.recorder.R
import com.sentinel.recorder.monitor.MetricSample
import com.sentinel.recorder.ui.theme.LocalIsDarkTheme
import com.sentinel.recorder.ui.theme.SentinelPalette
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.max

private val CHART_TIME_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())

private fun formatChartTime(timestampMs: Long): String {
    return CHART_TIME_FORMATTER.format(
        Instant.ofEpochMilli(timestampMs).atZone(ZoneId.systemDefault()),
    )
}

private fun buildSmoothLinePath(points: List<Offset>): Path {
    val path = Path()
    if (points.isEmpty()) return path
    path.moveTo(points.first().x, points.first().y)
    for (i in 1 until points.size) {
        val prev = points[i - 1]
        val curr = points[i]
        val midX = (prev.x + curr.x) * 0.5f
        path.cubicTo(midX, prev.y, midX, curr.y, curr.x, curr.y)
    }
    return path
}

private fun buildSmoothAreaPath(points: List<Offset>, baselineY: Float): Path {
    val path = buildSmoothLinePath(points)
    if (points.isNotEmpty()) {
        path.lineTo(points.last().x, baselineY)
        path.lineTo(points.first().x, baselineY)
        path.close()
    }
    return path
}

@Composable
fun MemoryTrendChartCard(
    samples: List<MetricSample>,
    modifier: Modifier = Modifier,
) {
    val isDark = LocalIsDarkTheme.current
    val goldAccent = if (isDark) SentinelPalette.KinpakuGold else SentinelPalette.KinpakuGoldDeep

    val stats = remember(samples) {
        if (samples.isEmpty()) {
            null
        } else {
            val current = samples.last().processPssMb
            val peak = samples.maxOf { it.processPssMb }
            val min = samples.minOf { it.processPssMb }
            Triple(current, peak, min)
        }
    }

    val subtitle = stats?.let { (current, peak, min) ->
        stringResource(R.string.dashboard_chart_mem_stats, current, peak, min)
    } ?: stringResource(R.string.dashboard_chart_mem_empty)

    ElevatedCard(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.dashboard_chart_mem_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (samples.size < 2) {
                ChartSamplingPlaceholder(sampleCount = samples.size)
            } else {
                val (yMin, yMax) = remember(samples) {
                    val minVal = samples.minOf { it.processPssMb }
                    val maxVal = samples.maxOf { it.processPssMb }
                    val range = maxVal - minVal
                    val pad = max(range * 0.15f, max(4f, maxVal * 0.05f))
                    val lower = (minVal - pad).coerceAtLeast(0f)
                    val upper = max(maxVal + pad, lower + 10f)
                    lower to upper
                }
                val yMid = (yMin + yMax) * 0.5f
                val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(148.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxHeight()
                            .padding(end = 8.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                        horizontalAlignment = Alignment.End,
                    ) {
                        AxisTickLabel(String.format(Locale.US, "%.0fM", yMax))
                        AxisTickLabel(String.format(Locale.US, "%.0fM", yMid))
                        AxisTickLabel(String.format(Locale.US, "%.0fM", yMin))
                    }

                    Spacer(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .drawWithCache {
                                val topPad = 6.dp.toPx()
                                val bottomPad = 6.dp.toPx()
                                val plotHeight = (size.height - topPad - bottomPad).coerceAtLeast(1f)
                                val plotWidth = size.width.coerceAtLeast(1f)
                                val hairlinePx = 1.dp.toPx()
                                val gridYs = floatArrayOf(
                                    topPad,
                                    topPad + plotHeight * 0.5f,
                                    topPad + plotHeight,
                                )
                                val denom = (yMax - yMin).coerceAtLeast(1f)
                                val stepX = plotWidth / (samples.size - 1).coerceAtLeast(1)
                                val points = samples.mapIndexed { index, sample ->
                                    val normY = ((sample.processPssMb - yMin) / denom).coerceIn(0f, 1f)
                                    Offset(
                                        x = index * stepX,
                                        y = topPad + plotHeight * (1f - normY),
                                    )
                                }
                                val baselineY = topPad + plotHeight
                                val areaPath = buildSmoothAreaPath(points, baselineY)
                                val linePath = buildSmoothLinePath(points)
                                val areaBrush = Brush.verticalGradient(
                                    colors = listOf(
                                        goldAccent.copy(alpha = 0.28f),
                                        goldAccent.copy(alpha = 0.02f),
                                    ),
                                    startY = topPad,
                                    endY = baselineY,
                                )
                                val lineStroke = Stroke(
                                    width = 2.dp.toPx(),
                                    cap = StrokeCap.Round,
                                    join = StrokeJoin.Round,
                                )
                                val latest = points.last()
                                val outerRadius = 6.dp.toPx()
                                val innerRadius = 3.dp.toPx()

                                onDrawBehind {
                                    for (y in gridYs) {
                                        drawLine(
                                            color = gridColor,
                                            start = Offset(0f, y),
                                            end = Offset(plotWidth, y),
                                            strokeWidth = hairlinePx,
                                        )
                                    }
                                    drawPath(path = areaPath, brush = areaBrush)
                                    drawPath(path = linePath, color = goldAccent, style = lineStroke)
                                    drawCircle(
                                        color = goldAccent.copy(alpha = 0.25f),
                                        radius = outerRadius,
                                        center = latest,
                                    )
                                    drawCircle(
                                        color = goldAccent,
                                        radius = innerRadius,
                                        center = latest,
                                    )
                                }
                            },
                    )
                }

                ChartTimeRangeRow(
                    startMs = samples.first().timestampMs,
                    endMs = samples.last().timestampMs,
                    sampleCount = samples.size,
                )
            }
        }
    }
}

@Composable
fun BatteryAndCpuChartCard(
    samples: List<MetricSample>,
    drainRatePerHour: Float?,
    modifier: Modifier = Modifier,
) {
    val isDark = LocalIsDarkTheme.current
    val goldAccent = if (isDark) SentinelPalette.KinpakuGold else SentinelPalette.KinpakuGoldDeep
    val patinaAccent = if (isDark) SentinelPalette.VerdigrisPatina else SentinelPalette.VerdigrisPatinaDeep
    val vermilionAccent = if (isDark) SentinelPalette.Vermilion else SentinelPalette.VermilionLight

    val drainLabel = drainRatePerHour?.let {
        stringResource(R.string.dashboard_chart_drain_rate, it)
    } ?: stringResource(R.string.dashboard_chart_drain_estimating)
    val drainTint = when {
        drainRatePerHour == null -> MaterialTheme.colorScheme.onSurfaceVariant
        drainRatePerHour >= 10f -> vermilionAccent
        else -> patinaAccent
    }

    val latestSample = remember(samples) { samples.lastOrNull() }
    val latestStats = latestSample?.let { last ->
        val battText = if (last.batteryPercent >= 0) "${last.batteryPercent}%" else "--"
        val cpuText = String.format(Locale.US, "%.1f%%", last.cpuPercent)
        val tempText = last.batteryTempC?.let { String.format(Locale.US, " · %.1f°C", it) }.orEmpty()
        stringResource(R.string.dashboard_chart_batt_stats, battText, cpuText, tempText)
    }

    ElevatedCard(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.dashboard_chart_batt_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                if (latestStats != null) {
                    Text(
                        text = latestStats,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // Legend & drain rate pills
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LegendPill(
                    label = stringResource(R.string.dashboard_chart_legend_batt),
                    dotColor = patinaAccent,
                )
                LegendPill(
                    label = stringResource(R.string.dashboard_chart_legend_cpu),
                    dotColor = goldAccent,
                )
                DrainRatePill(
                    text = drainLabel,
                    accentColor = drainTint,
                )
            }

            if (samples.size < 2) {
                ChartSamplingPlaceholder(sampleCount = samples.size)
            } else {
                val cpuScaleMax = remember(samples) {
                    max(20f, samples.maxOf { it.cpuPercent })
                }
                val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(148.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Left Y-axis: Battery 0-100%
                    Column(
                        modifier = Modifier
                            .fillMaxHeight()
                            .padding(end = 6.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                        horizontalAlignment = Alignment.End,
                    ) {
                        AxisTickLabel("100%", color = patinaAccent.copy(alpha = 0.85f))
                        AxisTickLabel("50%", color = patinaAccent.copy(alpha = 0.85f))
                        AxisTickLabel("0%", color = patinaAccent.copy(alpha = 0.85f))
                    }

                    Spacer(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .drawWithCache {
                                val topPad = 6.dp.toPx()
                                val bottomPad = 6.dp.toPx()
                                val plotHeight = (size.height - topPad - bottomPad).coerceAtLeast(1f)
                                val plotWidth = size.width.coerceAtLeast(1f)
                                val hairlinePx = 1.dp.toPx()
                                val gridYs = floatArrayOf(
                                    topPad,
                                    topPad + plotHeight * 0.5f,
                                    topPad + plotHeight,
                                )
                                val stepX = plotWidth / (samples.size - 1).coerceAtLeast(1)
                                val baselineY = topPad + plotHeight

                                val batteryPoints = samples.mapIndexed { index, sample ->
                                    val normBattery = (sample.batteryPercent.coerceIn(0, 100) / 100f)
                                    Offset(
                                        x = index * stepX,
                                        y = topPad + plotHeight * (1f - normBattery),
                                    )
                                }
                                val cpuPoints = samples.mapIndexed { index, sample ->
                                    val normCpu = (sample.cpuPercent.coerceIn(0f, cpuScaleMax) / cpuScaleMax)
                                    Offset(
                                        x = index * stepX,
                                        y = topPad + plotHeight * (1f - normCpu),
                                    )
                                }

                                val batteryAreaPath = buildSmoothAreaPath(batteryPoints, baselineY)
                                val cpuAreaPath = buildSmoothAreaPath(cpuPoints, baselineY)
                                val batteryLinePath = buildSmoothLinePath(batteryPoints)
                                val cpuLinePath = buildSmoothLinePath(cpuPoints)

                                val batteryBrush = Brush.verticalGradient(
                                    colors = listOf(
                                        patinaAccent.copy(alpha = 0.20f),
                                        patinaAccent.copy(alpha = 0.01f),
                                    ),
                                    startY = topPad,
                                    endY = baselineY,
                                )
                                val cpuBrush = Brush.verticalGradient(
                                    colors = listOf(
                                        goldAccent.copy(alpha = 0.22f),
                                        goldAccent.copy(alpha = 0.01f),
                                    ),
                                    startY = topPad,
                                    endY = baselineY,
                                )
                                val lineStroke = Stroke(
                                    width = 2.dp.toPx(),
                                    cap = StrokeCap.Round,
                                    join = StrokeJoin.Round,
                                )
                                val lastBatt = batteryPoints.last()
                                val lastCpu = cpuPoints.last()
                                val dotRadius = 3.dp.toPx()

                                onDrawBehind {
                                    for (y in gridYs) {
                                        drawLine(
                                            color = gridColor,
                                            start = Offset(0f, y),
                                            end = Offset(plotWidth, y),
                                            strokeWidth = hairlinePx,
                                        )
                                    }
                                    drawPath(path = batteryAreaPath, brush = batteryBrush)
                                    drawPath(path = cpuAreaPath, brush = cpuBrush)
                                    drawPath(path = batteryLinePath, color = patinaAccent, style = lineStroke)
                                    drawPath(path = cpuLinePath, color = goldAccent, style = lineStroke)
                                    drawCircle(color = patinaAccent, radius = dotRadius, center = lastBatt)
                                    drawCircle(color = goldAccent, radius = dotRadius, center = lastCpu)
                                }
                            },
                    )

                    // Right Y-axis: CPU 0..max(20, maxCpu)
                    Column(
                        modifier = Modifier
                            .fillMaxHeight()
                            .padding(start = 6.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                        horizontalAlignment = Alignment.Start,
                    ) {
                        AxisTickLabel(
                            String.format(Locale.US, "%.0f%%", cpuScaleMax),
                            color = goldAccent.copy(alpha = 0.9f),
                        )
                        AxisTickLabel(
                            String.format(Locale.US, "%.0f%%", cpuScaleMax * 0.5f),
                            color = goldAccent.copy(alpha = 0.9f),
                        )
                        AxisTickLabel(
                            "0%",
                            color = goldAccent.copy(alpha = 0.9f),
                        )
                    }
                }

                ChartTimeRangeRow(
                    startMs = samples.first().timestampMs,
                    endMs = samples.last().timestampMs,
                    sampleCount = samples.size,
                )
            }

            Text(
                text = stringResource(R.string.dashboard_chart_batt_note),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ChartSamplingPlaceholder(sampleCount: Int) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .height(96.dp),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.dashboard_chart_sampling, sampleCount),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ChartTimeRangeRow(
    startMs: Long,
    endMs: Long,
    sampleCount: Int,
) {
    val startLabel = remember(startMs) { formatChartTime(startMs) }
    val endLabel = remember(endMs) { formatChartTime(endMs) }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = startLabel,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = stringResource(R.string.dashboard_chart_points, sampleCount),
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
        )
        Text(
            text = endLabel,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun AxisTickLabel(
    text: String,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        fontFamily = FontFamily.Monospace,
        color = color,
    )
}

@Composable
private fun LegendPill(
    label: String,
    dotColor: Color,
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = dotColor.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, dotColor.copy(alpha = 0.35f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .background(color = dotColor, shape = CircleShape),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun DrainRatePill(
    text: String,
    accentColor: Color,
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = accentColor.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.40f)),
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
            color = accentColor,
        )
    }
}
