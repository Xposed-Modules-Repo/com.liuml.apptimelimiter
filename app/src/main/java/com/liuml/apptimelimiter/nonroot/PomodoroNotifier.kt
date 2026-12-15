package com.liuml.apptimelimiter.nonroot

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.annotation.SuppressLint
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.PendingIntentCompat
import com.liuml.apptimelimiter.MainActivity
import com.liuml.apptimelimiter.R
import com.liuml.apptimelimiter.core.PomodoroPhase
import com.liuml.apptimelimiter.core.PomodoroState
import com.liuml.apptimelimiter.data.RuleRepository
import com.liuml.apptimelimiter.localization.AppLocaleController
import com.liuml.apptimelimiter.localization.SupportedLanguage
import java.text.DateFormat
import java.util.Date

internal class PomodoroNotifier(context: Context) {
    private val app = context.applicationContext

    fun canNotify(): Boolean = Build.VERSION.SDK_INT < 33 ||
        app.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun show(state: PomodoroState) {
        if (!canNotify()) return
        if (Build.VERSION.SDK_INT >= 26) app.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(CHANNEL, app.getString(R.string.pomodoro_notification_channel), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val english = AppLocaleController.resolvedLanguage(
            app,
            RuleRepository(app).getGlobalSettings().languageMode,
        ) == SupportedLanguage.ENGLISH
        val phase = when (state.phase) {
            PomodoroPhase.FOCUS -> if (english) "Focus" else "专注"
            PomodoroPhase.SHORT_BREAK -> if (english) "Short break" else "短休"
            PomodoroPhase.LONG_BREAK -> if (english) "Long break" else "长休"
        }
        val remaining = (state.phaseEndElapsed - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        val end = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(System.currentTimeMillis() + remaining))
        val intent = PendingIntentCompat.getActivity(
            app, REQUEST_CODE, android.content.Intent(app, MainActivity::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT, false,
        )
        NotificationManagerCompat.from(app).notify(
            NOTIFICATION_ID,
            NotificationCompat.Builder(app, CHANNEL)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(if (english) "Pomodoro: $phase" else "番茄钟：$phase")
                .setContentText(if (english) "Ends at $end" else "预计 $end 结束")
                .setContentIntent(intent)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .build(),
        )
    }

    fun cancel() { NotificationManagerCompat.from(app).cancel(NOTIFICATION_ID) }

    companion object {
        private const val CHANNEL = "pomodoro_phase"
        private const val NOTIFICATION_ID = 0x504f4d
        private const val REQUEST_CODE = 0x504f4d
    }
}
