package com.saurabh.offgridchat.call

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.PowerManager
import android.os.SystemClock
import com.saurabh.offgridchat.core.BluetoothController
import com.saurabh.offgridchat.core.CallSignal
import com.saurabh.offgridchat.protocol.CallCipher
import com.saurabh.offgridchat.protocol.VoiceCodec
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.util.Base64
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

enum class CallPhase { CALLING, RINGING, INCOMING, ACTIVE, ENDED }

data class CallState(
    val callId: String,
    val nodeId: String,
    val name: String,
    val phase: CallPhase,
    /** [SystemClock.elapsedRealtime] when both sides were connected. */
    val activeSince: Long = 0L,
    val muted: Boolean = false,
    val speaker: Boolean = false,
    val endReason: String? = null
)

/**
 * One person-to-person call at a time. Both phones must be directly connected: audio is never sent through a
 * relay. All call state is changed on the main thread.
 */
@Singleton
class CallManager @Inject constructor(
    @ApplicationContext private val app: Context,
    private val bt: BluetoothController
) {
    private class Session(val callId: String, val nodeId: String, key: ByteArray, val isCaller: Boolean) {
        val keyText: String = Base64.getEncoder().encodeToString(key)
        val cipher = CallCipher(key, isCaller)
        val outgoingAudio = Channel<ShortArray>(4, BufferOverflow.DROP_OLDEST)
        val jobs = mutableListOf<Job>()

        /** Set once the other phone has been contacted, so a lost link can end the call. */
        var linked = false

        @Volatile
        var audio: CallAudio? = null

        @Volatile
        var lastAudioAt = 0L
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val ringer = CallRinger(app)
    private val notifications = CallNotifications(app)

    @Suppress("DEPRECATION")
    private val proximityLock = (app.getSystemService(Context.POWER_SERVICE) as PowerManager).let {
        if (it.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK))
            it.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "OffGridChat:call")
                .apply { setReferenceCounted(false) }
        else null
    }

    private val _state = MutableStateFlow<CallState?>(null)
    val state: StateFlow<CallState?> = _state.asStateFlow()

    @Volatile
    private var session: Session? = null
    private var screenVisible = false
    private val signalOrder = Mutex()

    init {
        scope.launch { bt.callSignals.collect(::onSignal) }
        scope.launch {
            bt.socketStates.collect { sockets ->
                val current = session ?: return@collect
                if (current.linked && sockets.values.none { it.authenticated && it.nodeId == current.nodeId })
                    finish(current, "Connection lost", tellPeer = false)
            }
        }
        // Runs on the Bluetooth reader thread of that connection.
        bt.onCallAudio = { nodeId, frame ->
            session?.takeIf { it.nodeId == nodeId }?.let { current ->
                val audio = current.audio
                if (audio != null) current.cipher.open(frame)?.let(VoiceCodec::decode)?.let {
                    current.lastAudioAt = SystemClock.elapsedRealtime()
                    audio.play(it)
                }
            }
        }
    }

    /** Needs RECORD_AUDIO. Returns false when another call is already going on. */
    fun call(nodeId: String, name: String): Boolean {
        if (session != null || phoneIsInCall()) return false
        val current = Session(UUID.randomUUID().toString(), nodeId, CallCipher.newKey(), isCaller = true)
        begin(current, CallState(current.callId, nodeId, name, CallPhase.CALLING))
        startService()
        updateProximity()
        current.jobs += scope.launch {
            val ready = withTimeoutOrNull(CONNECT_TIMEOUT) { bt.prepareCall(nodeId) } ?: false
            if (session !== current) return@launch
            if (!ready || !signal(current, INVITE)) {
                finish(current, "Couldn't reach $name. Keep both phones close, with OffGrid open.", tellPeer = false)
                return@launch
            }
            current.linked = true
            delay(RING_TIMEOUT)
            finish(current, "No answer")
        }
        return true
    }

    /** Needs RECORD_AUDIO and a visible screen, which Android requires to start using the microphone. */
    fun accept(callId: String) {
        val current = session ?: return
        if (current.callId != callId || _state.value?.phase != CallPhase.INCOMING) return
        scope.launch { signal(current, ACCEPT) }
        activate(current)
    }

    /** Hang up, cancel or decline, whichever fits the current state. */
    fun hangUp(callId: String? = null) {
        val current = session ?: return
        if (callId != null && current.callId != callId) return
        val declined = _state.value?.phase == CallPhase.INCOMING
        finish(current, if (declined) "Call declined" else "Call ended", peerMessage = if (declined) DECLINE else END)
    }

    fun toggleMute() {
        val audio = session?.audio ?: return
        audio.muted = !audio.muted
        _state.update { it?.copy(muted = audio.muted) }
    }

    fun toggleSpeaker() {
        val audio = session?.audio ?: return
        val on = _state.value?.speaker != true
        audio.setSpeaker(on)
        _state.update { it?.copy(speaker = on) }
        updateProximity()
    }

    /** The full-screen call replaces the incoming-call banner while it is visible. */
    fun setScreenVisible(visible: Boolean) {
        screenVisible = visible
        updateIncomingNotification()
    }

    private suspend fun onSignal(signal: CallSignal) {
        val message = runCatching { JSONObject(signal.payload) }.getOrNull() ?: return
        val callId = message.optString("call")
        if (callId.isEmpty() || callId.length > 64) return
        val kind = message.optString("kind")
        if (kind == INVITE) {
            val key = runCatching { Base64.getDecoder().decode(message.optString("key")) }.getOrNull()
            if (key?.size == CallCipher.KEY_BYTES) onInvite(signal, callId, key)
            return
        }
        val current = session?.takeIf { it.callId == callId && it.nodeId == signal.nodeId } ?: return
        val phase = _state.value?.phase
        val waiting = current.isCaller && (phase == CallPhase.CALLING || phase == CallPhase.RINGING)
        when (kind) {
            RINGING -> if (waiting && phase == CallPhase.CALLING) {
                _state.update { it?.copy(phase = CallPhase.RINGING) }
                ringer.ringbackTone()
            }
            ACCEPT -> if (waiting) activate(current)
            DECLINE -> if (waiting) finish(current, "Call declined", tellPeer = false)
            BUSY -> if (waiting) finish(current, "On another call", tellPeer = false)
            END -> finish(current, if (phase == CallPhase.INCOMING) "Missed call" else "Call ended", tellPeer = false)
        }
    }

    private suspend fun onInvite(invite: CallSignal, callId: String, key: ByteArray) {
        val current = session
        val incoming = Session(callId, invite.nodeId, key, isCaller = false).apply { linked = true }
        if (current != null) {
            val phase = _state.value?.phase
            val bothCalling = current.nodeId == invite.nodeId && current.isCaller &&
                (phase == CallPhase.CALLING || phase == CallPhase.RINGING)
            when {
                current.callId == callId -> Unit
                // Both pressed call at once. Both phones keep the call of the lower node ID.
                bothCalling && bt.localNodeId() < invite.nodeId -> Unit
                bothCalling -> {
                    current.jobs.forEach { it.cancel() }
                    begin(incoming, CallState(callId, invite.nodeId, invite.name, CallPhase.CALLING))
                    scope.launch { signal(incoming, ACCEPT) }
                    activate(incoming)
                }
                else -> signal(incoming, BUSY)
            }
            return
        }
        if (phoneIsInCall()) {
            signal(incoming, BUSY)
            return
        }
        begin(incoming, CallState(callId, invite.nodeId, invite.name, CallPhase.INCOMING))
        ringer.ring()
        updateIncomingNotification()
        incoming.jobs += scope.launch {
            signal(incoming, RINGING)
            delay(RING_TIMEOUT + 5_000L) // The caller normally gives up first.
            finish(incoming, "Missed call")
        }
    }

    private fun begin(next: Session, state: CallState) {
        session = next
        _state.value = state
        bt.setCallInProgress(true)
    }

    private fun activate(current: Session) {
        current.jobs.forEach { it.cancel() }
        current.jobs.clear()
        ringer.stop()
        val encoder = VoiceCodec.Encoder()
        val audio = CallAudio(app) { current.outgoingAudio.trySend(it) }
        if (!audio.start()) {
            finish(current, "Microphone is not available")
            return
        }
        current.lastAudioAt = SystemClock.elapsedRealtime()
        current.audio = audio
        _state.update { it?.copy(phase = CallPhase.ACTIVE, activeSince = SystemClock.elapsedRealtime()) }
        updateIncomingNotification()
        startService()
        updateProximity()
        current.jobs += scope.launch(Dispatchers.IO) {
            for (frame in current.outgoingAudio) {
                bt.sendCallAudio(current.nodeId, current.cipher.seal(encoder.encode(frame)))
            }
        }
        current.jobs += scope.launch {
            while (true) {
                delay(1_000)
                if (SystemClock.elapsedRealtime() - current.lastAudioAt > SILENT_LINK_TIMEOUT)
                    finish(current, "Connection lost")
            }
        }
    }

    private fun finish(current: Session, reason: String, tellPeer: Boolean = true, peerMessage: String = END) {
        if (session !== current) return
        val last = _state.value ?: return
        session = null
        ringer.stop()
        current.audio?.stop()
        current.audio = null
        current.outgoingAudio.close()
        if (tellPeer) scope.launch { signal(current, peerMessage) }
        _state.value = last.copy(phase = CallPhase.ENDED, endReason = reason)
        bt.setCallInProgress(false)
        updateIncomingNotification()
        updateProximity()
        app.stopService(Intent(app, CallService::class.java))
        if (last.phase == CallPhase.INCOMING && peerMessage != DECLINE) notifications.showMissed(last)
        scope.launch {
            delay(ENDED_SCREEN_MILLIS)
            _state.update { if (it?.callId == current.callId && it.phase == CallPhase.ENDED) null else it }
        }
        current.jobs.forEach { it.cancel() } // Last: one of these jobs may be the one running this function.
    }

    private suspend fun signal(target: Session, kind: String): Boolean {
        val message = JSONObject().put("kind", kind).put("call", target.callId)
        if (kind == INVITE) message.put("key", target.keyText)
        // In order, so hanging up at once can't overtake the invitation and leave the other phone ringing.
        return signalOrder.withLock { bt.sendCallSignal(target.nodeId, message.toString()) }
    }

    private fun updateIncomingNotification() {
        val current = _state.value
        if (current?.phase == CallPhase.INCOMING && !screenVisible) notifications.showIncoming(current)
        else notifications.cancelIncoming()
    }

    private fun updateProximity() {
        val current = _state.value
        val nearEar = current != null && !current.speaker &&
            current.phase in listOf(CallPhase.CALLING, CallPhase.RINGING, CallPhase.ACTIVE)
        runCatching {
            if (nearEar) proximityLock?.acquire(MAX_PROXIMITY_MILLIS)
            else if (proximityLock?.isHeld == true) proximityLock.release()
        }
    }

    /** Keeps the microphone working when the user leaves the app during a call. */
    private fun startService() {
        runCatching { app.startService(Intent(app, CallService::class.java)) }
    }

    private fun phoneIsInCall(): Boolean =
        (app.getSystemService(Context.AUDIO_SERVICE) as AudioManager).mode in
            listOf(AudioManager.MODE_IN_CALL, AudioManager.MODE_IN_COMMUNICATION)

    private companion object {
        const val INVITE = "INVITE"
        const val RINGING = "RINGING"
        const val ACCEPT = "ACCEPT"
        const val DECLINE = "DECLINE"
        const val BUSY = "BUSY"
        const val END = "END"
        const val CONNECT_TIMEOUT = 35_000L
        const val RING_TIMEOUT = 45_000L
        const val SILENT_LINK_TIMEOUT = 10_000L
        const val ENDED_SCREEN_MILLIS = 2_500L
        const val MAX_PROXIMITY_MILLIS = 4 * 60 * 60 * 1000L
    }
}
