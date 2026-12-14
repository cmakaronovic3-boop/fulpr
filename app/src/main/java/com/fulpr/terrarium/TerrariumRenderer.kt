package com.fulpr.terrarium

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

enum class Sky { CLEAR, PARTLY, CLOUDY, FOG, RAIN, SNOW, STORM }

internal fun clamp01(x: Float): Float = if (x < 0f) 0f else if (x > 1f) 1f else x
internal fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
internal fun smooth(e0: Float, e1: Float, x: Float): Float {
    val t = clamp01((x - e0) / (e1 - e0))
    return t * t * (3f - 2f * t)
}

internal fun col(v: Long): Int = v.toInt()

internal fun mix(c1: Int, c2: Int, t: Float): Int {
    val k = clamp01(t)
    return Color.argb(
        (Color.alpha(c1) + (Color.alpha(c2) - Color.alpha(c1)) * k).toInt(),
        (Color.red(c1) + (Color.red(c2) - Color.red(c1)) * k).toInt(),
        (Color.green(c1) + (Color.green(c2) - Color.green(c1)) * k).toInt(),
        (Color.blue(c1) + (Color.blue(c2) - Color.blue(c1)) * k).toInt()
    )
}

internal fun withAlpha(c: Int, a: Float): Int =
    Color.argb((clamp01(a) * 255f).toInt(), Color.red(c), Color.green(c), Color.blue(c))

private val PI_F = PI.toFloat()
private val TAU = (2.0 * PI).toFloat()

/** Состояние мира: время суток в городе, восход/закат и погода. */
class TerrariumState(
    val minuteOfDay: Float,
    val sunriseMin: Float,
    val sunsetMin: Float,
    val sky: Sky
) {
    /** 0 — глубокая ночь, 1 — полный день. Плавный переход ±40 минут вокруг восхода и заката. */
    val light: Float = run {
        val up = clamp01((minuteOfDay - (sunriseMin - 40f)) / 80f)
        val down = clamp01(((sunsetMin + 40f) - minuteOfDay) / 80f)
        smooth(0f, 1f, up) * smooth(0f, 1f, down)
    }

    val isMorning: Boolean = minuteOfDay < (sunriseMin + sunsetMin) / 2f

    val cloudiness: Float = when (sky) {
        Sky.CLEAR -> 0f
        Sky.PARTLY -> 0.15f
        Sky.CLOUDY -> 0.5f
        Sky.FOG -> 0.55f
        Sky.SNOW -> 0.55f
        Sky.RAIN -> 0.7f
        Sky.STORM -> 0.85f
    }

    fun phaseLabel(): String = when {
        light > 0.75f -> "День · растения цветут"
        light > 0.08f -> if (isMorning) "Рассвет · террариум просыпается" else "Закат · цветы закрываются"
        else -> "Ночь · всё спит, светлячки в деле"
    }
}

/** Рисует весь террариум в заданный прямоугольник холста. t — время анимации в секундах. */
class TerrariumRenderer {

    private class Plant(val type: Int, val x: Float, val h: Float, val seed: Float, val hue: Float)
    private class Star(val x: Float, val y: Float, val r: Float, val b: Float, val sp: Float, val ph: Float)
    private class Cloud(val x: Float, val y: Float, val s: Float, val sp: Float)
    private class Fly(val x: Float, val y: Float, val sp: Float, val ph: Float)
    private class Drop(val x: Float, val ph: Float, val sp: Float, val len: Float)

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val rect = RectF()

    private val plants: List<Plant>
    private val stars: List<Star>
    private val clouds: List<Cloud>
    private val flies: List<Fly>
    private val drops: List<Drop>
    private val flakes: List<Drop>

    init {
        val r = Random(7)
        // type: 0 — папоротник, 1 — цветок, 2 — светящийся гриб
        plants = listOf(
            Plant(0, 0.16f, 0.30f, 0.2f, 0f),
            Plant(1, 0.29f, 0.40f, 0.8f, 335f),
            Plant(0, 0.47f, 0.38f, 0.5f, 0f),
            Plant(1, 0.61f, 0.33f, 0.1f, 280f),
            Plant(2, 0.37f, 0.085f, 0.3f, 0f),
            Plant(0, 0.75f, 0.27f, 0.9f, 0f),
            Plant(2, 0.82f, 0.11f, 0.6f, 0f),
            Plant(1, 0.89f, 0.25f, 0.4f, 25f),
            Plant(2, 0.09f, 0.07f, 0.7f, 0f)
        )
        stars = List(36) {
            Star(r.nextFloat(), r.nextFloat(), 0.003f + r.nextFloat() * 0.004f,
                0.5f + r.nextFloat() * 0.5f, 0.6f + r.nextFloat() * 1.4f, r.nextFloat() * 6.28f)
        }
        clouds = List(6) { i ->
            Cloud(r.nextFloat() * 1.2f, 0.07f + (i % 3) * 0.12f + r.nextFloat() * 0.04f,
                0.20f + r.nextFloat() * 0.12f, 0.4f + r.nextFloat())
        }
        flies = List(16) {
            Fly(0.1f + r.nextFloat() * 0.8f, 0.3f + r.nextFloat() * 0.45f,
                0.5f + r.nextFloat(), r.nextFloat() * 6.28f)
        }
        drops = List(90) {
            Drop(r.nextFloat(), r.nextFloat(), 0.9f + r.nextFloat() * 0.6f, 0.025f + r.nextFloat() * 0.02f)
        }
        flakes = List(48) {
            Drop(r.nextFloat(), r.nextFloat(), 0.08f + r.nextFloat() * 0.07f, 0.006f + r.nextFloat() * 0.006f)
        }
    }

    fun draw(c: Canvas, w: Float, h: Float, s: TerrariumState, t: Float) {
        val m = min(w, h) * 0.035f
        val jar = RectF(m, m, w - m, h - m)
        val rad = min(jar.width(), jar.height()) * 0.13f
        val jarPath = Path()
        jarPath.addRoundRect(jar, rad, rad, Path.Direction.CW)

        val saved = c.save()
        c.clipPath(jarPath)
        c.translate(jar.left, jar.top)
        val jw = jar.width()
        val jh = jar.height()
        drawSky(c, jw, jh, s, t)
        drawGround(c, jw, jh, s, t)
        drawPlants(c, jw, jh, s, t)
        drawNightLife(c, jw, jh, s, t)
        drawWeatherFront(c, jw, jh, s, t)
        c.restoreToCount(saved)

        drawGlass(c, jar, rad)
    }

    private fun groundY(x: Float, w: Float, h: Float): Float =
        h * 0.80f + sin(x / w * 5.5f + 0.6f) * h * 0.014f

    // ---------------------------------------------------------------- небо

    private fun drawSky(c: Canvas, w: Float, h: Float, s: TerrariumState, t: Float) {
        val light = s.light
        val cloud = s.cloudiness

        var top = mix(col(0xFF04070F), col(0xFF2F7BD3), light)
        var bot = mix(col(0xFF0E1A36), col(0xFF9ED2F4), light)
        val twilight = 1f - abs(2f * light - 1f)
        bot = mix(bot, col(0xFFF59E5B), twilight * 0.65f * (1f - cloud * 0.6f))
        top = mix(top, col(0xFF5B5FC7), twilight * 0.35f)
        val gray = mix(col(0xFF141A28), col(0xFF8E9BAE), light)
        top = mix(top, gray, cloud * 0.8f)
        bot = mix(bot, gray, cloud * 0.72f)

        p.style = Paint.Style.FILL
        p.shader = LinearGradient(0f, 0f, 0f, h, top, bot, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p)
        p.shader = null

        // звёзды
        val starA = (1f - light) * (1f - cloud)
        if (starA > 0.02f) {
            for (st in stars) {
                val tw = 0.65f + 0.35f * sin(t * st.sp + st.ph)
                p.color = withAlpha(Color.WHITE, starA * tw * st.b)
                c.drawCircle(st.x * w, st.y * h * 0.55f, st.r * w, p)
            }
        }

        // солнце
        val span = max(60f, s.sunsetMin - s.sunriseMin)
        val mod = s.minuteOfDay
        if (mod > s.sunriseMin - 30f && mod < s.sunsetMin + 30f) {
            val pr = clamp01((mod - s.sunriseMin) / span)
            val sx = lerp(0.1f, 0.9f, pr) * w
            val sy = h * (0.66f - 0.5f * sin(PI_F * pr))
            val a = (1f - cloud * 0.85f) * clamp01(light * 2.5f)
            if (a > 0.02f) {
                val sunC = mix(col(0xFFFFD27A), col(0xFFFF9A4D), twilight)
                p.color = withAlpha(sunC, 0.10f * a); c.drawCircle(sx, sy, w * 0.20f, p)
                p.color = withAlpha(sunC, 0.18f * a); c.drawCircle(sx, sy, w * 0.13f, p)
                p.color = withAlpha(sunC, 0.35f * a); c.drawCircle(sx, sy, w * 0.085f, p)
                p.color = withAlpha(col(0xFFFFF4C2), a); c.drawCircle(sx, sy, w * 0.055f, p)
            }
        }

        // луна
        val moonA = (1f - light) * (1f - cloud * 0.9f)
        if (moonA > 0.02f) {
            val nightLen = max(60f, 1440f - span)
            val q = clamp01(
                if (mod >= s.sunsetMin) (mod - s.sunsetMin) / nightLen
                else (mod + 1440f - s.sunsetMin) / nightLen
            )
            val mx = lerp(0.1f, 0.9f, q) * w
            val my = h * (0.66f - 0.5f * sin(PI_F * q))
            p.color = withAlpha(col(0xFFBFD0FF), 0.10f * moonA); c.drawCircle(mx, my, w * 0.15f, p)
            p.color = withAlpha(col(0xFFBFD0FF), 0.20f * moonA); c.drawCircle(mx, my, w * 0.09f, p)
            p.color = withAlpha(col(0xFFEAF0FF), moonA); c.drawCircle(mx, my, w * 0.055f, p)
            p.color = withAlpha(col(0xFFC3CCE3), moonA * 0.8f)
            c.drawCircle(mx - w * 0.016f, my - w * 0.010f, w * 0.012f, p)
            c.drawCircle(mx + w * 0.014f, my + w * 0.014f, w * 0.009f, p)
            c.drawCircle(mx + w * 0.012f, my - w * 0.020f, w * 0.006f, p)
        }

        // облака
        val n = when (s.sky) {
            Sky.CLEAR -> 0
            Sky.PARTLY -> 2
            Sky.CLOUDY -> 5
            Sky.FOG -> 2
            Sky.RAIN -> 5
            Sky.SNOW -> 5
            Sky.STORM -> 6
        }
        if (n > 0) {
            val dark = when (s.sky) {
                Sky.RAIN -> 0.35f
                Sky.STORM -> 0.6f
                else -> 0f
            }
            val cc = mix(mix(col(0xFF2A3246), col(0xFFF4F7FB), light), col(0xFF39414F), dark)
            p.color = withAlpha(cc, 0.94f)
            for (i in 0 until n) {
                val cl = clouds[i]
                val cx = ((cl.x + t * cl.sp * 0.01f) % 1.5f - 0.25f) * w
                val cy = cl.y * h
                val r = cl.s * w * 0.5f
                c.drawCircle(cx, cy, r, p)
                c.drawCircle(cx - r * 0.95f, cy + r * 0.25f, r * 0.7f, p)
                c.drawCircle(cx + r * 1.0f, cy + r * 0.3f, r * 0.75f, p)
                rect.set(cx - r * 1.55f, cy + r * 0.1f, cx + r * 1.7f, cy + r * 0.98f)
                c.drawRoundRect(rect, r * 0.45f, r * 0.45f, p)
            }
        }
    }

    // --------------------------------------------------------------- земля

    private fun addEdge(w: Float, h: Float) {
        val step = w / 24f
        var x = 0f
        path.lineTo(0f, groundY(0f, w, h))
        while (x < w) {
            x = min(x + step, w)
            path.lineTo(x, groundY(x, w, h))
        }
    }

    private fun drawGround(c: Canvas, w: Float, h: Float, s: TerrariumState, t: Float) {
        val light = s.light
        val wet = if (s.sky == Sky.RAIN || s.sky == Sky.STORM) 0.35f else 0f
        var soil = mix(col(0xFF2A1E17), col(0xFF6B4A33), light)
        soil = mix(soil, col(0xFF1A1511), wet)
        val deep = mix(soil, col(0xFF0D0907), 0.6f)

        path.reset()
        path.moveTo(0f, h)
        addEdge(w, h)
        path.lineTo(w, h)
        path.close()
        p.style = Paint.Style.FILL
        p.shader = LinearGradient(0f, h * 0.78f, 0f, h, soil, deep, Shader.TileMode.CLAMP)
        c.drawPath(path, p)
        p.shader = null

        // трава (или снег) по верхнему краю
        path.reset()
        path.moveTo(0f, groundY(0f, w, h))
        addEdge(w, h)
        p.style = Paint.Style.STROKE
        p.strokeJoin = Paint.Join.ROUND
        p.strokeCap = Paint.Cap.ROUND
        p.strokeWidth = h * 0.028f
        p.color = mix(col(0xFF1F5B2E), col(0xFF3FA34D), light)
        c.drawPath(path, p)
        if (s.sky == Sky.SNOW) {
            c.save()
            c.translate(0f, -h * 0.006f)
            p.strokeWidth = h * 0.022f
            p.color = col(0xFFF1F6FF)
            c.drawPath(path, p)
            c.restore()
        }

        // камни
        p.style = Paint.Style.FILL
        p.color = mix(col(0xFF2C323C), col(0xFF8A929E), light)
        rect.set(w * 0.03f, h * 0.835f, w * 0.11f, h * 0.885f); c.drawOval(rect, p)
        rect.set(w * 0.86f, h * 0.845f, w * 0.95f, h * 0.90f); c.drawOval(rect, p)

        // лужа с кругами на воде во время дождя
        if (wet > 0f) {
            p.color = withAlpha(col(0xFF8FBFFF), 0.28f)
            rect.set(w * 0.40f, h * 0.855f, w * 0.64f, h * 0.90f)
            c.drawOval(rect, p)
            val ph = (t * 0.7f) % 1f
            p.style = Paint.Style.STROKE
            p.strokeWidth = max(1f, w * 0.003f)
            p.color = withAlpha(Color.WHITE, 0.45f * (1f - ph))
            val rw = w * 0.10f * ph
            val rh = h * 0.016f * ph
            rect.set(w * 0.52f - rw, h * 0.878f - rh, w * 0.52f + rw, h * 0.878f + rh)
            c.drawOval(rect, p)
            p.style = Paint.Style.FILL
        }
    }

    // ------------------------------------------------------------ растения

    private fun drawPlants(c: Canvas, w: Float, h: Float, s: TerrariumState, t: Float) {
        val light = s.light
        val growth = lerp(0.82f, 1f, light)               // днём тянутся к свету
        val droop = 1f - smooth(0.05f, 0.55f, light)      // ночью листья опускаются
        val rainy = s.sky == Sky.RAIN || s.sky == Sky.STORM
        val bloom = smooth(0.25f, 0.85f, light) * (if (rainy) 0.55f else 1f)
        val wind = when (s.sky) {
            Sky.STORM -> 0.10f
            Sky.RAIN -> 0.045f
            else -> 0.02f
        }
        val leaf = mix(col(0xFF1B4D2C), col(0xFF3DBE5E), light)
        val stem = mix(col(0xFF16401F), col(0xFF2E9A4B), light)

        for (pl in plants) {
            when (pl.type) {
                0 -> drawFern(c, w, h, pl, growth, droop, wind, t, leaf)
                1 -> drawFlower(c, w, h, pl, growth, droop, bloom, light, wind, t, stem, leaf)
                else -> drawMushroom(c, w, h, pl, light)
            }
        }
    }

    private fun drawFern(
        c: Canvas, w: Float, h: Float, pl: Plant,
        growth: Float, droop: Float, wind: Float, t: Float, color: Int
    ) {
        val bx = pl.x * w
        val by = groundY(bx, w, h) + 2f
        val len0 = pl.h * h * growth
        val n = 7
        p.style = Paint.Style.STROKE
        p.strokeCap = Paint.Cap.ROUND
        p.color = color
        for (k in 0 until n) {
            val f = k / (n - 1f) - 0.5f
            val spread = 1.15f * (1f + droop * 0.4f)
            val a = f * 2f * spread + sin(t * 1.1f + pl.seed * 6f + k * 0.7f) * wind
            val len = len0 * (0.72f + 0.28f * cos(f * PI_F))
            val ex = bx + sin(a) * len * 0.9f
            val ey = by - cos(a) * len * 0.85f + droop * len * 0.35f * abs(f * 2f)
            val cx = bx + sin(a) * len * 0.35f
            val cy = by - cos(a) * len * 0.95f

            p.strokeWidth = max(2f, w * 0.008f)
            path.reset()
            path.moveTo(bx, by)
            path.quadTo(cx, cy, ex, ey)
            c.drawPath(path, p)

            p.strokeWidth = max(1.5f, w * 0.005f)
            for (j in 1..8) {
                val u = j / 9f
                val iu = 1f - u
                val px = iu * iu * bx + 2f * iu * u * cx + u * u * ex
                val py = iu * iu * by + 2f * iu * u * cy + u * u * ey
                var tx = 2f * iu * (cx - bx) + 2f * u * (ex - cx)
                var ty = 2f * iu * (cy - by) + 2f * u * (ey - cy)
                val tl = max(0.001f, sqrt(tx * tx + ty * ty))
                tx /= tl
                ty /= tl
                val ll = len * 0.17f * (1f - u * 0.65f) * (1f - droop * 0.35f)
                val nx = -ty
                val ny = tx
                c.drawLine(px, py, px + (nx + tx * 0.6f) * ll, py + (ny + ty * 0.6f) * ll, p)
                c.drawLine(px, py, px + (-nx + tx * 0.6f) * ll, py + (-ny + ty * 0.6f) * ll, p)
            }
        }
        p.style = Paint.Style.FILL
    }

    private fun drawFlower(
        c: Canvas, w: Float, h: Float, pl: Plant,
        growth: Float, droop: Float, bloom: Float, light: Float, wind: Float, t: Float,
        stemColor: Int, leafColor: Int
    ) {
        val bx = pl.x * w
        val by = groundY(bx, w, h) + 2f
        val ht = pl.h * h * growth
        val sway = sin(t * 1.0f + pl.seed * 6f) * wind * ht * 1.2f
        val lean = (pl.seed - 0.5f) * ht * 0.25f
        val tx = bx + lean + sway
        val ty = by - ht + droop * ht * 0.12f
        val cx = bx + lean * 0.2f
        val cy = by - ht * 0.55f

        // стебель
        p.style = Paint.Style.STROKE
        p.strokeCap = Paint.Cap.ROUND
        p.strokeWidth = max(2f, w * 0.011f)
        p.color = stemColor
        path.reset()
        path.moveTo(bx, by)
        path.quadTo(cx, cy, tx, ty)
        c.drawPath(path, p)

        // листья на стебле
        p.style = Paint.Style.FILL
        p.color = leafColor
        val lw = max(3f, w * 0.014f)
        val ll = ht * 0.22f
        for (idx in 0..1) {
            val u = if (idx == 0) 0.38f else 0.58f
            val iu = 1f - u
            val px = iu * iu * bx + 2f * iu * u * cx + u * u * tx
            val py = iu * iu * by + 2f * iu * u * cy + u * u * ty
            val rightDeg = -35f + droop * 55f
            val leftDeg = -145f - droop * 55f
            c.save()
            c.translate(px, py)
            c.rotate(if (idx == 0) rightDeg else leftDeg)
            rect.set(0f, -lw, ll, lw)
            c.drawOval(rect, p)
            c.restore()
        }

        // цветок: ночью бутон закрыт, днём раскрывается
        val r = w * 0.038f
        val petalLen = r * (0.55f + 0.75f * bloom)
        val petalW = r * (0.30f + 0.12f * bloom)
        val petalColor = Color.HSVToColor(floatArrayOf(pl.hue, 0.55f, 0.42f + 0.55f * light))
        val petals = 8
        p.color = petalColor
        for (i in 0 until petals) {
            val full = ((i * TAU / petals + PI_F) % TAU) - PI_F
            val closed = (i - (petals - 1) / 2f) * 0.09f
            val ang = lerp(closed, full, bloom)
            c.save()
            c.translate(tx, ty)
            c.rotate(ang * 180f / PI_F)
            rect.set(-petalW, -petalLen, petalW, 0f)
            c.drawOval(rect, p)
            c.restore()
        }
        p.color = mix(col(0xFF8A6A12), col(0xFFFFD54A), light)
        c.drawCircle(tx, ty, r * (0.28f + 0.14f * bloom), p)
    }

    private fun drawMushroom(c: Canvas, w: Float, h: Float, pl: Plant, light: Float) {
        val bx = pl.x * w
        val by = groundY(bx, w, h) + 1f
        val hh = pl.h * h
        val sw = hh * 0.28f
        p.style = Paint.Style.FILL
        p.color = mix(col(0xFF4A4F55), col(0xFFE8DFCF), light)
        c.drawRoundRect(bx - sw / 2f, by - hh * 0.7f, bx + sw / 2f, by, sw * 0.3f, sw * 0.3f, p)
        p.color = mix(col(0xFF1E8FB0), col(0xFFD64545), light)
        rect.set(bx - hh * 0.65f, by - hh * 1.0f, bx + hh * 0.65f, by - hh * 0.38f)
        c.drawArc(rect, 180f, 180f, true, p)
        p.color = withAlpha(Color.WHITE, 0.55f + 0.3f * light)
        c.drawCircle(bx - hh * 0.28f, by - hh * 0.62f, hh * 0.07f, p)
        c.drawCircle(bx + hh * 0.12f, by - hh * 0.72f, hh * 0.08f, p)
        c.drawCircle(bx + hh * 0.36f, by - hh * 0.56f, hh * 0.05f, p)
    }

    // --------------------------------------------- светлячки и грибы ночью

    private fun drawNightLife(c: Canvas, w: Float, h: Float, s: TerrariumState, t: Float) {
        val a = clamp01((0.35f - s.light) / 0.25f) * (if (s.sky == Sky.STORM) 0.5f else 1f)
        if (a <= 0.01f) return
        p.style = Paint.Style.FILL

        for (f in flies) {
            val fx = (f.x + 0.05f * sin(t * 0.35f * f.sp + f.ph)) * w
            val fy = (f.y + 0.035f * sin(t * 0.5f * f.sp + f.ph * 1.7f)) * h
            val blink = 0.55f + 0.45f * sin(t * 1.6f * f.sp + f.ph * 3f)
            val b = a * blink
            val r = w * 0.012f
            p.color = withAlpha(col(0xFFE8FF5A), 0.10f * b); c.drawCircle(fx, fy, r * 4.2f, p)
            p.color = withAlpha(col(0xFFE8FF5A), 0.22f * b); c.drawCircle(fx, fy, r * 2.4f, p)
            p.color = withAlpha(col(0xFFF8FFB0), 0.95f * b); c.drawCircle(fx, fy, r * 0.8f, p)
        }

        for (pl in plants) {
            if (pl.type != 2) continue
            val bx = pl.x * w
            val by = groundY(bx, w, h)
            val hh = pl.h * h
            val g = a * (0.6f + 0.4f * sin(t * 1.3f + pl.seed * 5f))
            p.color = withAlpha(col(0xFF5AF0FF), 0.12f * g); c.drawCircle(bx, by - hh * 0.6f, hh * 2.4f, p)
            p.color = withAlpha(col(0xFF5AF0FF), 0.25f * g); c.drawCircle(bx, by - hh * 0.6f, hh * 1.4f, p)
        }
    }

    // ----------------------------------------- туман, дождь, снег, молния

    private fun drawWeatherFront(c: Canvas, w: Float, h: Float, s: TerrariumState, t: Float) {
        val gy = h * 0.84f

        if (s.sky == Sky.FOG) {
            p.style = Paint.Style.FILL
            for (i in 0 until 5) {
                val off = sin(t * 0.25f + i * 1.7f) * w * 0.06f
                p.color = withAlpha(mix(col(0xFF3A4352), col(0xFFE6ECF2), s.light), 0.22f)
                rect.set(-w * 0.2f + off, h * (0.30f + i * 0.11f), w * 1.2f + off, h * (0.36f + i * 0.11f))
                c.drawRoundRect(rect, h * 0.03f, h * 0.03f, p)
            }
        }

        if (s.sky == Sky.RAIN || s.sky == Sky.STORM) {
            val n = if (s.sky == Sky.STORM) 90 else 55
            p.style = Paint.Style.STROKE
            p.strokeCap = Paint.Cap.ROUND
            p.strokeWidth = max(1.5f, w * 0.004f)
            p.color = withAlpha(col(0xFFB4D2FF), if (s.sky == Sky.STORM) 0.6f else 0.48f)
            for (i in 0 until n) {
                val d = drops[i]
                val yy = ((d.ph + t * d.sp * 0.9f) % 1f) * gy
                val xx = d.x * w * 1.1f - yy * 0.12f
                val len = h * d.len
                c.drawLine(xx, yy, xx - len * 0.25f, yy + len, p)
            }
            p.style = Paint.Style.FILL
        }

        if (s.sky == Sky.SNOW) {
            p.style = Paint.Style.FILL
            p.color = withAlpha(Color.WHITE, 0.92f)
            for (d in flakes) {
                val yy = ((d.ph + t * d.sp) % 1f) * gy
                val xx = d.x * w + sin(t * 0.8f + d.ph * TAU) * w * 0.02f
                c.drawCircle(xx, yy, w * d.len, p)
            }
        }

        if (s.sky == Sky.STORM) {
            val ph = t % 7.3f
            if (ph > 6.9f && ph < 7.15f) {
                c.drawColor(withAlpha(Color.WHITE, 0.30f))
                p.style = Paint.Style.STROKE
                p.strokeWidth = max(2f, w * 0.01f)
                p.strokeJoin = Paint.Join.ROUND
                p.color = col(0xFFFFFBE0)
                path.reset()
                path.moveTo(w * 0.55f, h * 0.05f)
                path.lineTo(w * 0.50f, h * 0.25f)
                path.lineTo(w * 0.56f, h * 0.27f)
                path.lineTo(w * 0.47f, h * 0.52f)
                c.drawPath(path, p)
                p.style = Paint.Style.FILL
            }
        }
    }

    // --------------------------------------------------------------- стекло

    private fun drawGlass(c: Canvas, jar: RectF, rad: Float) {
        val w = jar.width()
        p.style = Paint.Style.FILL
        p.shader = LinearGradient(
            jar.left, jar.top, jar.right, jar.bottom,
            intArrayOf(
                withAlpha(Color.WHITE, 0.16f),
                withAlpha(Color.WHITE, 0f),
                withAlpha(col(0xFFA0C8FF), 0.08f)
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        c.drawRoundRect(jar, rad, rad, p)
        p.shader = null

        p.style = Paint.Style.STROKE
        p.strokeWidth = max(2f, w * 0.012f)
        p.color = withAlpha(col(0xFFBFE0FF), 0.55f)
        c.drawRoundRect(jar, rad, rad, p)

        p.strokeCap = Paint.Cap.ROUND
        p.strokeWidth = max(2f, w * 0.014f)
        p.color = withAlpha(Color.WHITE, 0.28f)
        c.drawLine(
            jar.left + w * 0.045f, jar.top + rad * 1.15f,
            jar.left + w * 0.045f, jar.top + jar.height() * 0.55f, p
        )
        p.style = Paint.Style.FILL
        c.drawCircle(jar.left + w * 0.045f, jar.top + jar.height() * 0.62f, w * 0.007f, p)
    }
}
