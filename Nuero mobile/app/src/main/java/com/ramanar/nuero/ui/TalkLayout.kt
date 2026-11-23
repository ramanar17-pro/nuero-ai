package com.ramanar.nuero.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
    Box(Modifier.fillMaxWidth().padding(top = 16.dp, start = 16.dp, end = 16.dp).height(40.dp)) {
        Text("Nuero", color = Look.Grey, fontSize = 16.sp, modifier = Modifier.align(Alignment.Center))
        // Can't change during a conversation, like Settings.
        ModeSwitch(personal, enabled = !active && !askingPasskey, onMode, Modifier.align(Alignment.CenterEnd))
    }
    BoxWithConstraints(Modifier.fillMaxWidth().weight(1.3f), contentAlignment = Alignment.Center) {
        val diameter = minOf(248.dp, maxWidth * 0.72f, maxHeight * 0.9f)
        LiveOrb(diameter, Modifier.clickable(
            interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onTalkOrStop))
    }
    ArcOfLight()
    Text(
        when (state) {
            UiState.Idle -> "Tap the drop to talk"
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
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 28.dp, end = 28.dp, bottom = 20.dp),
            horizontalArrangement = if (healthOn) Arrangement.SpaceBetween else Arrangement.SpaceEvenly,
        ) {
            if (healthOn) RoundButton("Scan food", Icons24.SCAN, onClick = onScan)
            RoundButton(if (active) "Stop" else "Talk", if (active) Icons24.STOP else Icons24.MIC,
                main = true, filledIcon = active, onClick = onTalkOrStop)
            // Settings can't open during a conversation: the passkey box lives on this screen.
            RoundButton("Settings", Icons24.SETTINGS, enabled = !active, onClick = onSettings)
        }
    }
}

@Composable
private fun RoundButton(
    label: String,
    icon: String,
    main: Boolean = false,
    filledIcon: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier.width(76.dp).alpha(if (enabled) 1f else 0.4f)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val circle = if (main) Modifier.background(Color.White, CircleShape) else Modifier.border(1.dp, Look.Line, CircleShape)
        Box(Modifier.size(60.dp).then(circle), contentAlignment = Alignment.Center) {
            LineIcon(icon, if (main) Color.Black else Color.White, if (filledIcon) 22.dp else 26.dp, filledIcon)
        }
        Text(label, color = Look.Soft, fontSize = 13.sp, maxLines = 1, modifier = Modifier.padding(top = 10.dp))
    }
}

/** Top corner: "Normal" answers any voice, "Personal" only the owner's. */
@Composable
private fun ModeSwitch(personal: Boolean, enabled: Boolean, onMode: (Boolean) -> Unit, modifier: Modifier) {
    Row(modifier.alpha(if (enabled) 1f else 0.4f).border(1.dp, Look.Line, CircleShape).padding(3.dp)) {
        for ((label, isPersonal) in listOf("Normal" to false, "Personal" to true)) {
            val on = personal == isPersonal
            Box(
                Modifier.clip(CircleShape).background(if (on) Color.White else Color.Transparent)
                    .clickable(enabled = enabled && !on, role = Role.Button) { onMode(isPersonal) }
                    .semantics { contentDescription = "$label mode" + if (on) ", on" else "" }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) { Text(label, color = if (on) Color.Black else Look.Soft, fontSize = 12.sp, maxLines = 1) }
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
