package com.saurabh.offgridchat.screens

import android.Manifest
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.saurabh.offgridchat.call.CallActivity
import com.saurabh.offgridchat.call.CallPhase
import com.saurabh.offgridchat.call.CallState
import com.saurabh.offgridchat.ui.components.AuroraBackground
import com.saurabh.offgridchat.ui.components.OgAvatar
import com.saurabh.offgridchat.ui.theme.LocalOgAccent
import com.saurabh.offgridchat.ui.theme.LocalOgColors
import com.saurabh.offgridchat.viewmodel.CallViewModel
import kotlinx.coroutines.delay

private val AnswerGreen = Color(0xFF22C55E)
private val EndRed = Color(0xFFEF4444)

/** Full-screen voice call: incoming, outgoing and ongoing. */
@Composable
fun CallScreen(
    call: CallState,
    onAccept: () -> Unit,
    onHangUp: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleSpeaker: () -> Unit
) {
    val colors = LocalOgColors.current
    AuroraBackground {
        Column(
            Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("OffGrid voice call", fontSize = 13.sp, color = colors.textMuted)
            Spacer(Modifier.weight(1f))
            CallAvatar(call.name, pulsing = call.phase != CallPhase.ACTIVE && call.phase != CallPhase.ENDED)
            Spacer(Modifier.height(28.dp))
            Text(
                call.name,
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold,
                color = colors.text,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(8.dp))
            Text(
                when (call.phase) {
                    CallPhase.CALLING -> "Calling…"
                    CallPhase.RINGING -> "Ringing…"
                    CallPhase.INCOMING -> "Incoming voice call"
                    CallPhase.ACTIVE -> callDuration(call.activeSince)
                    CallPhase.ENDED -> call.endReason ?: "Call ended"
                },
                fontSize = 16.sp,
                color = if (call.phase == CallPhase.ACTIVE) colors.ok else colors.textMuted,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.weight(2f))
            Row(
                Modifier.fillMaxWidth().heightIn(min = 104.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                when (call.phase) {
                    CallPhase.INCOMING -> {
                        RoundCallButton(Icons.Filled.CallEnd, "Decline", EndRed, onClick = onHangUp)
                        RoundCallButton(Icons.Filled.Call, "Accept", AnswerGreen, onClick = onAccept)
                    }
                    CallPhase.ACTIVE -> {
                        ToggleCallButton(
                            if (call.muted) Icons.Filled.MicOff else Icons.Filled.Mic,
                            if (call.muted) "Unmute" else "Mute", call.muted, onToggleMute
                        )
                        RoundCallButton(Icons.Filled.CallEnd, "End", EndRed, onClick = onHangUp)
                        ToggleCallButton(
                            Icons.AutoMirrored.Filled.VolumeUp, "Speaker", call.speaker, onToggleSpeaker
                        )
                    }
                    CallPhase.CALLING, CallPhase.RINGING ->
                        RoundCallButton(Icons.Filled.CallEnd, "Cancel", EndRed, onClick = onHangUp)
                    CallPhase.ENDED -> Unit
                }
            }
        }
    }
}

@Composable
private fun callDuration(since: Long): String {
    val seconds by produceState(0L, since) {
        while (true) {
            value = (SystemClock.elapsedRealtime() - since) / 1000
            delay(500)
        }
    }
    val minutes = seconds / 60
    return if (minutes >= 60) "%d:%02d:%02d".format(minutes / 60, minutes % 60, seconds % 60)
    else "%02d:%02d".format(minutes, seconds % 60)
}

@Composable
private fun CallAvatar(name: String, pulsing: Boolean) {
    val accent = LocalOgAccent.current
    val progress = if (pulsing) rememberInfiniteTransition(label = "call").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Restart),
        label = "pulse"
    ) else null
    OgAvatar(
        name,
        Modifier.drawBehind {
            val shown = progress?.value ?: return@drawBehind
            for (offset in listOf(0f, 0.5f)) {
                val p = (shown + offset) % 1f
                drawCircle(accent.a1.copy(alpha = 0.35f * (1f - p)), radius = size.minDimension / 2 * (1f + 0.55f * p))
            }
        },
        size = 132.dp
    )
}

@Composable
private fun RoundCallButton(
    icon: ImageVector, label: String, color: Color, iconTint: Color = Color.White,
    modifier: Modifier = Modifier, onClick: () -> Unit
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            modifier
                .size(72.dp)
                .clip(CircleShape)
                .background(color)
                .clickable(role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = label, tint = iconTint, modifier = Modifier.size(32.dp))
        }
        Text(label, fontSize = 13.sp, color = LocalOgColors.current.textMuted)
    }
}

@Composable
private fun ToggleCallButton(icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
    val colors = LocalOgColors.current
    val accent = LocalOgAccent.current
    RoundCallButton(
        icon, label,
        color = if (on) accent.a1 else colors.fill,
        iconTint = if (on) accent.on else colors.text,
        modifier = Modifier.border(1.dp, colors.border, CircleShape),
        onClick = onClick
    )
}

/** Small round call button for people's cards. */
@Composable
fun CallIconButton(name: String, onClick: () -> Unit) {
    val colors = LocalOgColors.current
    Box(
        Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(AnswerGreen.copy(alpha = 0.16f))
            .border(1.dp, colors.border, CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            Icons.Filled.Call, contentDescription = "Call $name",
            tint = AnswerGreen, modifier = Modifier.size(20.dp)
        )
    }
}

/** Returns a function that calls (nodeId, name), asking for the microphone first when needed. */
@Composable
fun rememberCallStarter(vm: CallViewModel = hiltViewModel()): (String, String) -> Unit {
    val context = LocalContext.current
    var pendingNode by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingName by rememberSaveable { mutableStateOf("") }
    fun start(nodeId: String, name: String) {
        if (vm.call(nodeId, name)) context.startActivity(CallActivity.intent(context))
        else Toast.makeText(context, "You're already on a call", Toast.LENGTH_SHORT).show()
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val nodeId = pendingNode
        pendingNode = null
        if (!granted) Toast.makeText(context, CallActivity.MICROPHONE_NEEDED, Toast.LENGTH_LONG).show()
        else if (nodeId != null) start(nodeId, pendingName)
    }
    return { nodeId, name ->
        if (CallActivity.hasMicrophone(context)) start(nodeId, name)
        else {
            pendingNode = nodeId
            pendingName = name
            permission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
}
