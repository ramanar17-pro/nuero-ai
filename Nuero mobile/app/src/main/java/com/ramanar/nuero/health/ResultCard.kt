package com.ramanar.nuero.health

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Grey = Color(0xFF9999BB)

private fun ringColour(band: String) = when (band) {
    "green" -> Color(0xFF7FD69B)
    "amber" -> Color(0xFFFFC857)
    else -> Color(0xFFFF6B6B)
}

/** The meal Nuero judged: foods, the health ring, what's good, what to change, and tomorrow's order. */
@Composable
fun ResultCard(report: MealReport, wrong: Boolean, onDone: () -> Unit, onAgain: () -> Unit, onWrong: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().background(Color.Black).verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(24.dp))
        Text(report.foods.joinToString(" · "), color = Color.White, fontSize = 19.sp)
        Spacer(Modifier.height(20.dp))
        HealthRing(report.healthPercent, ringColour(report.band))
        report.calories?.let {
            Text("about $it kcal", color = Grey, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
        }
        Spacer(Modifier.height(20.dp))
        Column(modifier = Modifier.fillMaxWidth()) {
            if (report.good.isNotEmpty()) Line("Good", report.good, Color(0xFF7FD69B))
            if (report.improve.isNotEmpty()) Line("Change", report.improve, Color(0xFFFFC857))
            if (report.tomorrow.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                Text("Tomorrow's order", color = Color.White, fontSize = 17.sp)
                for ((meal, items) in report.tomorrow) Line(meal.ifEmpty { "•" }, items, Color(0xFF8AE6FF))
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(if (wrong) "Tell Nuero what it really was, sir." else "Health scores are guidance, not medical advice.",
            color = if (wrong) Color(0xFF8AE6FF) else Grey, fontSize = if (wrong) 15.sp else 12.sp)
        Spacer(Modifier.height(20.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onWrong, modifier = Modifier.weight(1f)) { Text("That's wrong", fontSize = 13.sp) }
            OutlinedButton(onClick = onAgain, modifier = Modifier.weight(1f)) { Text("Scan again", fontSize = 13.sp) }
            Button(onClick = onDone, modifier = Modifier.weight(1f)) { Text("Done", fontSize = 13.sp) }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun Line(label: String, text: String, colour: Color) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(label, color = colour, fontSize = 15.sp, modifier = Modifier.padding(end = 10.dp))
        Text(text, color = Color.White, fontSize = 15.sp, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun HealthRing(percent: Int, colour: Color) {
    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(150.dp)) {
        Canvas(modifier = Modifier.size(150.dp)) {
            val stroke = 14.dp.toPx()
            val inset = stroke / 2
            val arcSize = Size(size.width - stroke, size.height - stroke)
            drawArc(Color(0xFF222233), -90f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(stroke))
            drawArc(colour, -90f, 360f * percent / 100f, false, Offset(inset, inset), arcSize,
                style = Stroke(stroke, cap = StrokeCap.Round))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("$percent%", color = colour, fontSize = 34.sp)
            Text("healthy", color = Grey, fontSize = 13.sp)
        }
    }
}
