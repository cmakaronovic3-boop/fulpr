package com.fulpr.terrarium

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.TextView

class MainActivity : Activity() {

    private lateinit var terrarium: TerrariumView
    private lateinit var tvCity: TextView
    private lateinit var tvTemp: TextView
    private lateinit var tvCond: TextView
    private lateinit var tvExtra: TextView
    private lateinit var tvPhase: TextView

    private val handler = Handler(Looper.getMainLooper())
    private var weather: WeatherRepo.Weather? = null
    private var fetching = false

    private val tick = object : Runnable {
        override fun run() {
            render()
            handler.postDelayed(this, 15_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        terrarium = findViewById<TerrariumView>(R.id.terrarium)
        tvCity = findViewById<TextView>(R.id.tv_city)
        tvTemp = findViewById<TextView>(R.id.tv_temp)
        tvCond = findViewById<TextView>(R.id.tv_cond)
        tvExtra = findViewById<TextView>(R.id.tv_extra)
        tvPhase = findViewById<TextView>(R.id.tv_phase)
        weather = WeatherRepo.cached(applicationContext)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    override fun onResume() {
        super.onResume()
        terrarium.start()
        LiveWidgetService.start(this)
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    override fun onPause() {
        super.onPause()
        terrarium.stop()
        handler.removeCallbacks(tick)
    }

    private fun refresh() {
        if (fetching) return
        fetching = true
        val app = applicationContext
        Thread {
            val fresh = WeatherRepo.load(app)
            runOnUiThread {
                fetching = false
                if (fresh != null) weather = fresh
                render()
            }
        }.start()
    }

    private fun render() {
        val w = weather
        terrarium.setWeather(w)
        val card = WeatherRepo.card(w)
        tvCity.text = card.city
        tvTemp.text = card.temp
        tvCond.text = card.cond
        tvExtra.text = card.extra
        tvPhase.text = card.phase
        if (w == null || System.currentTimeMillis() - w.fetchedAt > 10 * 60 * 1000L) refresh()
    }
}
