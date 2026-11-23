package com.ramanar.nuero.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.scale
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ramanar.nuero.PasskeyBar
import com.ramanar.nuero.UiState
import com.ramanar.nuero.voice.PasskeyPrompt

/** Talk (design B1): pure black, the big orb, a thin arc of light, the status and round buttons. */
@Composable
fun TalkLayout(
    state: UiState,
    covered: Boolean,
    healthOn: Boolean,
    onTalkOrStop: () -> Unit,
    onScan: () -> Unit,
    onSettings: () -> Unit,
    personal: Boolean = false,
    onMode: (personal: Boolean) -> Unit = {},
) {
    Column(
        modifier = Modifier.fillMaxSize().background(Color.Black).systemBarsPadding().displayCutoutPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (!covered) TalkContent(state, healthOn, onTalkOrStop, onScan, onSettings, personal, onMode)  // covered: no second orb drawn
    }
}

@Composable
private fun ColumnScope.TalkContent(
    state: UiState,
    healthOn: Boolean,
    onTalkOrStop: () -> Unit,
    onScan: () -> Unit,
    onSettings: () -> Unit,
    personal: Boolean,
    onMode: (Boolean) -> Unit,
) {
    val active = state !is UiState.Idle && state !is UiState.Problem
    val askingPasskey by PasskeyPrompt.showing.collectAsState()
    Box(Modifier.fillMaxWidth().padding(top = 16.dp, start = 12.dp, end = 12.dp).height(36.dp)) {
        Text("Nuero", color = Look.Grey, fontSize = 16.sp, modifier = Modifier.align(Alignment.Center))
        // Can't change during a conversation, like Settings.
        ModeSwitch(personal, enabled = !active && !askingPasskey, onMode, Modifier.align(Alignment.TopEnd))
    }
    BoxWithConstraints(Modifier.fillMaxWidth().weight(1.3f), contentAlignment = Alignment.Center) {
        val diameter = minOf(196.dp, maxWidth * 0.56f, maxHeight * 0.8f)  // owner, 23 Nov: a little smaller
        LiveOrb(diameter, Modifier.clickable(
            interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onTalkOrStop))
    }
    ArcOfLight()
    Text(
        when (state) {
            UiState.Idle -> "Tap to talk"
            UiState.Connecting -> "Connecting..."
            UiState.Listening -> "Listening"
            UiState.Thinking -> "Thinking..."
            UiState.Speaking -> "Speaking"
            is UiState.Problem -> state.message
        },
        color = if (state is UiState.Problem) Look.Problem else Color.White,
        fontSize = if (active) 26.sp else 19.sp,
        fontWeight = FontWeight.Light,
        textAlign = TextAlign.Center,
        modifier = Modifier.padding(horizontal = 28.dp),
    )
    if (askingPasskey) {
        Box(Modifier.padding(horizontal = 20.dp)) { PasskeyBar() }
        Spacer(Modifier.height(16.dp))
    } else {
        Spacer(Modifier.weight(0.4f))
        // No Talk button (owner, 23 Nov): tapping the orb talks and stops.
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 28.dp, end = 28.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            if (healthOn) BubbleButton("Scan food", Icons24.SCAN, onClick = onScan)
            // Settings can't open during a conversation: the passkey box lives on this screen.
            BubbleButton("Settings", Icons24.SETTINGS, enabled = !active, onClick = onSettings)
        }
    }
}

/**
 * Scan food and Settings, made like little Nuero orbs (owner, 23 Nov): light yellow and pale green lights
 * turning inside, a faded blue glow around the edge, and a small bubble-like swell while pressed.
 */
@Composable
private fun BubbleButton(label: String, icon: String, enabled: Boolean = true, onClick: () -> Unit) {
    val press = remember { MutableInteractionSource() }
    val pressed by press.collectIsPressedAsState()
    val grow by animateFloatAsState(if (pressed) 1.12f else 1f,
        spring(dampingRatio = 0.45f, stiffness = 500f), label = "bubble")
    val turn by rememberInfiniteTransition(label = "turn").animateFloat(
        initialValue = 0f, targetValue = (2 * Math.PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(6000, easing = LinearEasing)), label = "spin")
    Column(
        modifier = Modifier.width(84.dp).alpha(if (enabled) 1f else 0.4f)
            .clickable(enabled = enabled, interactionSource = press, indication = null, role = Role.Button, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(68.dp).scale(grow), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val c = center
                val r = size.minDimension / 2 * 0.80f
                // the faded blue glow outside, like the big orb's
                drawCircle(Brush.radialGradient(listOf(Color(0x664A8DFF), Color(0x334A8DFF), Color.Transparent),
                    c, size.minDimension / 2), size.minDimension / 2, c)
                // the water
                drawCircle(Brush.radialGradient(listOf(Color(0xFF2B4F7A), Color(0xFF13284A)), c, r), r, c)
                // the turning lights: light yellow and pale green
                for ((colour, phase) in listOf(Color(0xFFFFF3A0) to 0f, Color(0xFFBDF5C6) to Math.PI.toFloat())) {
                    val p = Offset(c.x + r * 0.38f * kotlin.math.cos(turn + phase), c.y + r * 0.38f * kotlin.math.sin(turn + phase))
                    drawCircle(Brush.radialGradient(listOf(colour.copy(alpha = 0.85f), colour.copy(alpha = 0f)), p, r * 0.9f), r, c)
                }
                // a faded blue edge
                drawCircle(Brush.radialGradient(listOf(Color.Transparent, Color(0x004A8DFF), Color(0xAA6FA8FF)),
                    c, r), r, c, style = Stroke(1.5.dp.toPx()))
                // a small reflection, top-left
                drawCircle(Color.White.copy(alpha = 0.55f), r * 0.12f, Offset(c.x - r * 0.42f, c.y - r * 0.45f))
            }
            LineIcon(icon, Color(0xFF0B1426), 24.dp)
        }
        Text(label, color = Look.Soft, fontSize = 13.sp, maxLines = 1, modifier = Modifier.padding(top = 8.dp))
    }
}

/** Top corner: "Normal" answers any voice, "Personal" only the owner's. */
@Composable
private fun ModeSwitch(personal: Boolean, enabled: Boolean, onMode: (Boolean) -> Unit, modifier: Modifier) {
    Row(modifier.alpha(if (enabled) 1f else 0.4f).border(0.5.dp, Look.Line, CircleShape).padding(2.dp)) {
        for ((label, isPersonal) in listOf("Normal" to false, "Personal" to true)) {
            val on = personal == isPersonal
            Box(
                Modifier.clip(CircleShape).background(if (on) Color.White else Color.Transparent)
                    .clickable(enabled = enabled && !on, role = Role.Button) { onMode(isPersonal) }
                    .semantics { contentDescription = "$label mode" + if (on) ", on" else "" }
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                contentAlignment = Alignment.Center,
            ) { Text(label, color = if (on) Color.Black else Look.Soft, fontSize = 10.sp, maxLines = 1) }
        }
    }
}

@Composable
private fun ArcOfLight() {
    Canvas(Modifier.fillMaxWidth().height(90.dp)) {
        val middle = Offset(size.width / 2, 36.dp.toPx())
        val glow = size.width * 130f / 360f
        scale(1f, 32.dp.toPx() / glow, middle) {
            drawCircle(Brush.radialGradient(listOf(Look.Glow.copy(alpha = 0.5f), Color.Transparent), middle, glow), glow, middle)
        }
        val edge = 10.dp.toPx()
        val arc = Path().apply {
            moveTo(edge, 66.dp.toPx())
            quadraticTo(middle.x, 6.dp.toPx(), size.width - edge, 66.dp.toPx())
        }
        drawPath(arc, Brush.horizontalGradient(listOf(Color.Transparent, Color.White, Color.Transparent)),
            style = Stroke(2.5.dp.toPx()))
    }
}
