package com.kushal.focusorb.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.kushal.focusorb.insights.HeartRateLine
import java.time.Instant

@Composable
internal fun HeartRateChart(line: HeartRateLine, start: Instant, end: Instant) {
    val points = line.segments.flatten()
    val low = points.minOf { it.bpm }
    val high = points.maxOf { it.bpm }
    val average = Math.round(line.averageBpm ?: 0.0)
    val colour = MaterialTheme.colorScheme.primary
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val small = MaterialTheme.typography.bodyMedium
    Column(Modifier.semantics(mergeDescendants = true) {
        contentDescription = "Heart rate from ${Math.round(low)} to ${Math.round(high)}, average $average beats a minute"
    }) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Text("Heart rate", style = small)
            Text("$average average", style = small, color = muted)
        }
        Row(Modifier.fillMaxWidth().weight(1f).padding(vertical = 8.dp)) {
            Column(Modifier.fillMaxHeight().width(36.dp), Arrangement.SpaceBetween) {
                Text("${Math.round(high)}", style = MaterialTheme.typography.labelMedium, color = muted)
                Text("${Math.round(low)}", style = MaterialTheme.typography.labelMedium, color = muted)
            }
            Canvas(Modifier.weight(1f).fillMaxHeight().padding(vertical = 6.dp)) {
                val length = (end.toEpochMilli() - start.toEpochMilli()).coerceAtLeast(1).toFloat()
                // At least 10 beats tall, so a calm session isn't stretched into a dramatic one.
                val range = (high - low).coerceAtLeast(10.0)
                for (segment in line.segments) {
                    val path = Path()
                    segment.forEachIndexed { i, point ->
                        val x = (point.time.toEpochMilli() - start.toEpochMilli()) / length * size.width
                        val y = size.height * (1 - (point.bpm - low) / range).toFloat()
                        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawPath(path, colour, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            }
        }
    }
}
