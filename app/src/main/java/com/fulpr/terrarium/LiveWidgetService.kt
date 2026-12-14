package com.fulpr.terrarium

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock

/**
 * Пока включён экран, перерисовывает виджет каждую секунду — дождь идёт, светлячки мерцают.
 * Для этого Android требует постоянное уведомление (foreground service).
 */
class LiveWidgetService : Service() {

    private var thread: HandlerThread? = null
    private var bg: Handler? = null
    private var started = false
    private var screenOn = true
    private var lastFetch = 0L
    private var weather: WeatherRepo.Weather? = null
    private val t0 = SystemClock.uptimeMillis()

    private val loop = object : Runnable {
        override fun run() {
            if (!screenOn) return
            val ctx = this@LiveWidgetService.applicationContext
            val now = System.currentTimeMillis()
            if (weather == null || now - lastFetch > 10 * 60 * 1000L) {
                weather = WeatherRepo.load(ctx) ?: weather
                lastFetch = now
            }
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, TerrariumWidget::class.java))
            if (ids.isEmpty()) {
                stopSelf()
                return
            }
            val t = (SystemClock.uptimeMillis() - t0) / 1000f
            val views = TerrariumWidget.buildViews(ctx, weather, 300, t)
            for (id in ids) mgr.updateAppWidget(id, views)
            bg?.postDelayed(this, 1000L)
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            screenOn = intent.action != Intent.ACTION_SCREEN_OFF
            if (screenOn) {
                bg?.removeCallbacks(loop)
                bg?.post(loop)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = buildNotification()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, n)
        }
        if (!started) {
            started = true
            val th = HandlerThread("terrarium-live")
            th.start()
            thread = th
            bg = Handler(th.looper)
            val f = IntentFilter()
            f.addAction(Intent.ACTION_SCREEN_ON)
            f.addAction(Intent.ACTION_SCREEN_OFF)
            registerReceiver(screenReceiver, f)
            bg?.post(loop)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        if (started) {
            try {
                unregisterReceiver(screenReceiver)
            } catch (e: Exception) {
                // уже снят
            }
            bg?.removeCallbacksAndMessages(null)
            thread?.quitSafely()
            started = false
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    @Suppress("DEPRECATION")
    private fun buildNotification(): Notification {
        val b: Notification.Builder
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Живой виджет", NotificationManager.IMPORTANCE_MIN)
            )
            b = Notification.Builder(this, CHANNEL)
        } else {
            b = Notification.Builder(this)
        }
        return b.setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("Террариум идёт в реальном времени")
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val NOTIF_ID = 1
        private const val CHANNEL = "live_widget"

        fun start(context: Context) {
            val app = context.applicationContext
            val mgr = AppWidgetManager.getInstance(app)
            if (mgr.getAppWidgetIds(ComponentName(app, TerrariumWidget::class.java)).isEmpty()) return
            val i = Intent(app, LiveWidgetService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(i) else app.startService(i)
            } catch (e: Exception) {
                // из фона Android может не разрешить — запустится при открытии приложения
            }
        }
    }
}
