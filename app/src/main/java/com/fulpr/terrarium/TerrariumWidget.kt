package com.fulpr.terrarium

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.widget.RemoteViews

class TerrariumWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        schedule(context)
        LiveWidgetService.start(context)
        val pending = goAsync()
        val app = context.applicationContext
        Thread {
            try {
                val weather = WeatherRepo.load(app)
                for (id in ids) {
                    manager.updateAppWidget(id, buildViews(app, weather))
                }
            } catch (e: Exception) {
                // оставим прошлую картинку
            } finally {
                pending.finish()
            }
        }.start()
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_TICK) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, TerrariumWidget::class.java))
            if (ids.isNotEmpty()) onUpdate(context, manager, ids)
        } else {
            super.onReceive(context, intent)
        }
    }

    override fun onEnabled(context: Context) {
        schedule(context)
        LiveWidgetService.start(context)
    }

    override fun onDisabled(context: Context) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.cancel(tickIntent(context))
    }

    companion object {
        private const val ACTION_TICK = "com.fulpr.terrarium.TICK"

        private fun tickIntent(context: Context): PendingIntent {
            val i = Intent(context, TerrariumWidget::class.java).setAction(ACTION_TICK)
            return PendingIntent.getBroadcast(
                context, 0, i,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        }

        /** Перерисовываем виджет раз в минуту (не будя телефон), погоду из сети берём не чаще раза в 10 минут. */
        private fun schedule(context: Context) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            am.setRepeating(
                AlarmManager.RTC,
                System.currentTimeMillis() + 60_000L,
                60_000L,
                tickIntent(context)
            )
        }

        fun buildViews(
            context: Context,
            weather: WeatherRepo.Weather?,
            size: Int = 420,
            t: Float = (System.currentTimeMillis() / 1000L % 1000L).toFloat()
        ): RemoteViews {
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.drawColor(Color.BLACK)
            TerrariumRenderer().draw(canvas, size.toFloat(), size.toFloat(), WeatherRepo.stateFor(weather), t)

            val card = WeatherRepo.card(weather)
            val views = RemoteViews(context.packageName, R.layout.widget_terrarium)
            views.setImageViewBitmap(R.id.widget_image, bmp)
            views.setTextViewText(R.id.w_city, card.city)
            views.setTextViewText(R.id.w_temp, card.temp)
            views.setTextViewText(R.id.w_cond, card.cond)
            views.setTextViewText(R.id.w_extra, card.extra)
            views.setTextViewText(R.id.w_phase, card.phase)

            val open = PendingIntent.getActivity(
                context, 0, Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            views.setOnClickPendingIntent(R.id.widget_root, open)
            return views
        }
    }
}
