package com.ramanar.nuero.health

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ramanar.nuero.ui.Look
import com.ramanar.nuero.ui.keepTaps

private fun ringColour(band: String) = when (band) {
    "green" -> Look.Good
    "amber" -> Look.Warn
    else -> Look.Bad
}

/** Result (design A3): dark blue, the meal and its ring, Good and Change, tomorrow's order, three buttons. */
@Composable
fun ResultCard(report: MealReport, wrong: Boolean, onDone: () -> Unit, onAgain: () -> Unit, onWrong: () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(Look.Navy).keepTaps().systemBarsPadding().displayCutoutPadding()
            .padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 16.dp),
    ) {
        // Long meals scroll; the buttons stay near the thumb.
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().background(Look.Card, RoundedCornerShape(28.dp)).padding(20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                HealthRing(report.healthPercent, ringColour(report.band))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(report.foodsText, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Medium)
                    Text("healthy", color = Look.BlueGrey, fontSize = 14.sp)
                    report.calories?.let { Text("about $it kcal", color = Look.BlueGrey, fontSize = 13.sp) }
                }
            }
            if (report.good.isNotEmpty() || report.improve.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (report.good.isNotEmpty()) NoteCard("Good", report.good, Look.Good, Modifier.weight(1f))
                    if (report.improve.isNotEmpty()) NoteCard("Change", report.improve, Look.Warn, Modifier.weight(1f))
                }
            }
            if (report.tomorrow.isNotEmpty()) {
                Column(
                    Modifier.fillMaxWidth().background(Look.Card, RoundedCornerShape(28.dp)).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text("Tomorrow's order", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                    for ((meal, items) in report.tomorrow) {
                        Row(Modifier.fillMaxWidth()) {
                            Text(meal.ifEmpty { "•" }, color = Look.Glow, fontSize = 15.sp, modifier = Modifier.width(86.dp))
                            Text(items, color = Color.White, fontSize = 15.sp, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        Text(
            if (wrong) "Tell Nuero what it really was, ${com.ramanar.nuero.Address.inside}." else "Health scores are guidance, not medical advice.",
            color = if (wrong) Look.Glow else Look.BlueGrey,
            fontSize = if (wrong) 15.sp else 12.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("That's wrong", Look.Raised, Color.White, Modifier.weight(1f), onWrong)
            Pill("Scan again", Look.Raised, Color.White, Modifier.weight(1f), onAgain)
            Pill("Done", Look.Glow, Look.Navy, Modifier.weight(1f), onDone, bold = true)
        }
    }
}

@Composable
private fun NoteCard(label: String, text: String, colour: Color, modifier: Modifier) {
    Column(
        modifier.fillMaxHeight().background(Look.Card, RoundedCornerShape(24.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(label, color = colour, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        Text(text, color = Color.White, fontSize = 15.sp)
    }
}

@Composable
private fun Pill(label: String, back: Color, front: Color, modifier: Modifier, onClick: () -> Unit, bold: Boolean = false) {
    Button(
        onClick = onClick,
        modifier = modifier.height(56.dp),
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(containerColor = back, contentColor = front),
        contentPadding = PaddingValues(horizontal = 4.dp),
    ) { Text(label, fontSize = 13.sp, fontWeight = if (bold) FontWeight.Medium else FontWeight.Normal, maxLines = 1) }
}

@Composable
private fun HealthRing(percent: Int, colour: Color) {
    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(104.dp)) {
        Canvas(Modifier.size(104.dp)) {
            val stroke = 10.dp.toPx()
            val inset = stroke / 2
            val arcSize = Size(size.width - stroke, size.height - stroke)
            drawArc(Look.Raised, -90f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(stroke))
            drawArc(colour, -90f, 360f * percent / 100f, false, Offset(inset, inset), arcSize,
                style = Stroke(stroke, cap = StrokeCap.Round))
        }
        Text("$percent%", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Medium)
    }
}
