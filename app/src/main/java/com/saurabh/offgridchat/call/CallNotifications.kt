package com.saurabh.offgridchat.call

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import com.saurabh.offgridchat.MainActivity
import com.saurabh.offgridchat.R

/** The green/red incoming-call banner, the ongoing-call notification, and missed calls. */
internal class CallNotifications(private val context: Context) {
    private val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    init {
        // Silent on purpose: CallRinger plays the ringtone.
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_INCOMING, "Incoming calls", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ONGOING, "Ongoing call", NotificationManager.IMPORTANCE_LOW)
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_MISSED, "Missed calls", NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    @SuppressLint("MissingPermission")
    fun showIncoming(call: CallState) {
        val screen = screenIntent(1)
        val answer = screenIntent(2, call.callId)
        val notification = base(CHANNEL_INCOMING, call)
            .setContentText("Incoming voice call")
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setOngoing(true)
            .setContentIntent(screen)
            .setFullScreenIntent(screen, true) // Opens the call screen by itself when the phone is locked.
            .setStyle(NotificationCompat.CallStyle.forIncomingCall(person(call), hangUpIntent(call), answer))
            .build()
        runCatching { manager.notify(ID_INCOMING, notification) }
    }

    fun cancelIncoming() = manager.cancel(ID_INCOMING)

    fun ongoing(call: CallState): Notification = base(CHANNEL_ONGOING, call)
        .setContentText(if (call.phase == CallPhase.ACTIVE) "Voice call" else "Calling…")
        .setOngoing(true)
        .setContentIntent(screenIntent(1))
        .apply {
            if (call.phase == CallPhase.ACTIVE) {
                setUsesChronometer(true)
                setWhen(System.currentTimeMillis() - (SystemClock.elapsedRealtime() - call.activeSince))
            }
        }
        .setStyle(NotificationCompat.CallStyle.forOngoingCall(person(call), hangUpIntent(call)))
        .build()

    fun showMissed(call: CallState) {
        val open = PendingIntent.getActivity(context, 3, Intent(context, MainActivity::class.java), FLAGS)
        val notification = base(CHANNEL_MISSED, call)
            .setContentText("Missed voice call")
            .setCategory(NotificationCompat.CATEGORY_MISSED_CALL)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        runCatching { manager.notify("missed:${call.nodeId}", ID_MISSED, notification) }
    }

    private fun base(channel: String, call: CallState) = NotificationCompat.Builder(context, channel)
        .setSmallIcon(R.mipmap.ic_app_logo)
        .setContentTitle(call.name)
        .setCategory(NotificationCompat.CATEGORY_CALL)

    private fun person(call: CallState) =
        Person.Builder().setName(call.name.ifBlank { "Unknown" }).setImportant(true).build()

    private fun screenIntent(requestCode: Int, answerCallId: String? = null): PendingIntent =
        PendingIntent.getActivity(context, requestCode, CallActivity.intent(context, answerCallId), FLAGS)

    private fun hangUpIntent(call: CallState): PendingIntent = PendingIntent.getBroadcast(
        context, 4,
        Intent(context, CallActionReceiver::class.java).putExtra(CallActionReceiver.EXTRA_CALL_ID, call.callId),
        FLAGS
    )

    companion object {
        const val ID_INCOMING = 1002
        const val ID_ONGOING = 1003
        private const val ID_MISSED = 1004
        private const val CHANNEL_INCOMING = "offgrid_incoming_calls"
        private const val CHANNEL_ONGOING = "offgrid_ongoing_call"
        private const val CHANNEL_MISSED = "offgrid_missed_calls"
        private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    }
}
