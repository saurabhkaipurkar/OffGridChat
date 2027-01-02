package com.saurabh.offgridchat.call

import android.Manifest
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.saurabh.offgridchat.datastore.Preferences
import com.saurabh.offgridchat.screens.CallScreen
import com.saurabh.offgridchat.ui.theme.DefaultAccent
import com.saurabh.offgridchat.ui.theme.OffGridChatTheme
import com.saurabh.offgridchat.ui.theme.ThemeMode
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

/** A separate activity, so a call can appear over the lock screen without showing any chats. */
@AndroidEntryPoint
class CallActivity : ComponentActivity() {
    @Inject lateinit var calls: CallManager

    private var answering: String? = null
    private val microphone = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val callId = answering
        answering = null
        if (granted) callId?.let(calls::accept)
        else Toast.makeText(this, MICROPHONE_NEEDED, Toast.LENGTH_LONG).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        enableEdgeToEdge()
        answering = savedInstanceState?.getString(EXTRA_ANSWER)
        if (savedInstanceState == null) answerFrom(intent)
        lifecycleScope.launch {
            calls.state.collect { call ->
                if (call == null) finish()
                else if (call.phase == CallPhase.INCOMING) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
        setContent {
            val prefs = remember { Preferences(applicationContext) }
            val mode by prefs.themeFlow.collectAsStateWithLifecycle(initialValue = ThemeMode.System)
            val accent by prefs.accentFlow.collectAsStateWithLifecycle(initialValue = DefaultAccent)
            val state by calls.state.collectAsStateWithLifecycle()
            OffGridChatTheme(mode = mode, accent = accent) {
                state?.let { call ->
                    // An incoming call needs an answer; during a call, Back returns to the chats.
                    BackHandler(enabled = call.phase == CallPhase.INCOMING) { }
                    CallScreen(
                        call = call,
                        onAccept = { answer(call.callId) },
                        onHangUp = { calls.hangUp(call.callId) },
                        onToggleMute = calls::toggleMute,
                        onToggleSpeaker = calls::toggleSpeaker
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        answerFrom(intent)
    }

    override fun onStart() {
        super.onStart()
        calls.setScreenVisible(true)
    }

    override fun onStop() {
        calls.setScreenVisible(false)
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(EXTRA_ANSWER, answering)
    }

    private fun answerFrom(intent: Intent) {
        intent.getStringExtra(EXTRA_ANSWER)?.let(::answer)
    }

    private fun answer(callId: String) {
        if (hasMicrophone(this)) {
            calls.accept(callId)
            return
        }
        answering = callId
        val keyguard = getSystemService(KEYGUARD_SERVICE) as KeyguardManager
        if (!keyguard.isKeyguardLocked) microphone.launch(Manifest.permission.RECORD_AUDIO)
        // The permission question can't be shown over the lock screen.
        else keyguard.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() = microphone.launch(Manifest.permission.RECORD_AUDIO)
        })
    }

    companion object {
        private const val EXTRA_ANSWER = "answerCallId"
        const val MICROPHONE_NEEDED = "Allow the microphone in app settings to make and answer calls"

        fun intent(context: Context, answerCallId: String? = null): Intent =
            Intent(context, CallActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .apply { answerCallId?.let { putExtra(EXTRA_ANSWER, it) } }

        fun hasMicrophone(context: Context): Boolean = ContextCompat.checkSelfPermission(
            context, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }
}
