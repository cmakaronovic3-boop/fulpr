package com.fulpr.terrarium

import android.content.Context
import android.graphics.Canvas
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View

class TerrariumView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val renderer = TerrariumRenderer()
    private var weather: WeatherRepo.Weather? = null
    private var running = false
    private val startedAt = SystemClock.uptimeMillis()

    fun setWeather(w: WeatherRepo.Weather?) {
        weather = w
        invalidate()
    }

    fun start() {
        running = true
        invalidate()
    }

    fun stop() {
        running = false
    }

    override fun onDraw(canvas: Canvas) {
        val state = WeatherRepo.stateFor(weather)
        val t = (SystemClock.uptimeMillis() - startedAt) / 1000f
        renderer.draw(canvas, width.toFloat(), height.toFloat(), state, t)
        if (running) postInvalidateOnAnimation()
    }
}
