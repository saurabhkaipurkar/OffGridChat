package com.saurabh.offgridchat.call

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject

/** Runs only during a call, so Android keeps the microphone available outside the app. */
@AndroidEntryPoint
class CallService : Service() {
    @Inject lateinit var calls: CallManager

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val call = calls.state.value?.takeIf { it.phase != CallPhase.ENDED }
        if (call == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        val notification = CallNotifications(this).ongoing(call)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) startForeground(
                CallNotifications.ID_ONGOING, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            ) else startForeground(CallNotifications.ID_ONGOING, notification)
        } catch (e: Exception) {
            e.printStackTrace() // The call still works while its screen is open.
        }
        return START_NOT_STICKY
    }
}

/** Red button on the call notifications. */
class CallActionReceiver : BroadcastReceiver() {
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Calls {
        fun callManager(): CallManager
    }

    override fun onReceive(context: Context, intent: Intent) {
        val callId = intent.getStringExtra(EXTRA_CALL_ID) ?: return
        EntryPointAccessors.fromApplication(context.applicationContext, Calls::class.java)
            .callManager().hangUp(callId)
    }

    companion object {
        const val EXTRA_CALL_ID = "callId"
    }
}
