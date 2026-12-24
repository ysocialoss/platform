package cc.ysocial.android.newyear

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withClip
import androidx.core.graphics.withSave
import cc.ysocial.shared.contract.Rocket
import cc.ysocial.shared.contract.RocketColor
import cc.ysocial.shared.contract.RocketExplosion
import cc.ysocial.shared.contract.RocketLength
import cc.ysocial.shared.contract.RocketShape
import cc.ysocial.shared.contract.RocketTrail
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * Rockets, trails and explosions, the same as on the web. Everything is a function of time, so
 * nothing is simulated. What looks the same in every frame is drawn once and kept as a picture.
 */

internal val DefaultRocket = Rocket(RocketLength.MEDIUM, RocketShape.CLASSIC, RocketColor.GOLD, RocketTrail.SPARKS)

internal class RocketPalette(val a: Int, val b: Int, val c: Int, val dark: Int) {
    val tones = intArrayOf(a, b, c, Ink.Spark)
}

private val Palettes = mapOf(
    RocketColor.GOLD to RocketPalette(Ink.Gold, Ink.Coral, Ink.Pink, Ink.Amber),
    RocketColor.GREEN to RocketPalette(Ink.Green, Ink.Snow, Ink.Gold, Ink.Forest),
    RocketColor.CORAL to RocketPalette(Ink.Coral, Ink.Spark, Ink.Snow, Ink.Brick),
    RocketColor.PINK to RocketPalette(Ink.Pink, Ink.Snow, Ink.Coral, 0xFFE5748C.toInt()),
    RocketColor.WHITE to RocketPalette(Ink.Snow, Ink.Green, Ink.Coral, Ink.Mist),
    RocketColor.FOREST to RocketPalette(0xFF138A49.toInt(), Ink.Gold, Ink.Pink, Ink.Forest),
)
internal val RocketColor.palette: RocketPalette get() = Palettes.getValue(this)

private val RocketLength.body: Float
    get() = when (this) {
        RocketLength.SHORT -> 38f
        RocketLength.MEDIUM -> 58f
        RocketLength.LONG -> 84f
    }
internal val Rocket.height: Float get() = length.body + if (shape == RocketShape.HAT) 22 else 24

private const val TAU = (2 * PI).toFloat()

/** Always the same number between 0 and 1 for [n]. */
private fun noise(n: Int): Float {
    val value = sin(n * 127.1 + 11.7) * 43758.5453
    return (value - floor(value)).toFloat()
}

private fun bodyPath(shape: RocketShape, h: Float) = Path().apply {
    when (shape) {
        RocketShape.HAT -> {
            moveTo(-19f, 0f)
            quadTo(0f, 5f, 19f, 0f)
            lineTo(3f, -h - 14)
            quadTo(0f, -h - 18, -3f, -h - 14)
        }
        RocketShape.BULB -> {
            moveTo(-9f, 0f)
            cubicTo(-26f, -h * 0.35f, -21f, -h * 0.95f, 0f, -h - 16)
            cubicTo(21f, -h * 0.95f, 26f, -h * 0.35f, 9f, 0f)
        }
        RocketShape.BOTTLE -> addRoundRect(-10f, -h, 10f, 0f, 3f, 3f, Path.Direction.CW)
        RocketShape.CLASSIC -> {
            moveTo(-10f, 0f)
            cubicTo(-14f, -h * 0.3f, -14f, -h * 0.7f, -12f, -h)
            lineTo(12f, -h)
            cubicTo(14f, -h * 0.7f, 14f, -h * 0.3f, 10f, 0f)
        }
    }
    close()
}

/** The rocket without its flame. 0, 0 is the middle of its bottom edge. */
private fun drawBody(canvas: Canvas, rocket: Rocket) {
    val h = rocket.length.body
    val shape = rocket.shape
    val palette = rocket.color.palette
    val fill = fillPaint()
    fun fill(color: Int) = fill.apply { this.color = color }
    val shade = 0x21000000
    if (shape == RocketShape.BOTTLE) canvas.drawRect(3f, -h * 0.6f, 6.4f, 30 + h * 0.35f, fill(Ink.Amber))
    if (shape == RocketShape.CLASSIC || shape == RocketShape.BULB) {
        val out = if (shape == RocketShape.BULB) 19f else 22f
        val up = if (shape == RocketShape.BULB) 20f else 24f
        for (side in listOf(-1, 1)) {
            val fin = Path().apply {
                moveTo(side * 9f, -up)
                quadTo(side * out, -up * 0.6f, side * out, 7f)
                quadTo(side * 13f, 0f, side * 8f, -1f)
                close()
            }
            canvas.drawPath(fin, fill(palette.c))
            if (side > 0) canvas.drawPath(fin, fill(0x24000000))
        }
    }
    canvas.withClip(bodyPath(shape, h)) {
        drawRect(-32f, -h - 24, 32f, 10f, fill(palette.a))
        val band = strokePaint(9f, palette.b).apply { strokeCap = Paint.Cap.BUTT }
        var at = 10f
        while (at < h + 12) {
            drawPath(Path().apply { moveTo(-30f, -at - 5); quadTo(0f, -at + 7, 30f, -at - 5) }, band)
            at += 21
        }
        if (shape == RocketShape.HAT || shape == RocketShape.BULB) {
            for (index in 0 until ceil(h / 13).toInt()) {
                drawCircle((if (index % 2 == 1) 6 else -4) * (1 - index / (h / 8)), -12f - index * 14, 2.3f, fill(Ink.Snow))
            }
        }
        drawRect(4f, -h - 24, 36f, 10f, fill(shade))
    }
    val shine = Path().apply {
        when (shape) {
            RocketShape.HAT -> { moveTo(-10f, -10f); lineTo(-4f, -h * 0.72f) }
            RocketShape.BULB -> { moveTo(-11f, -h * 0.3f); quadTo(-13f, -h * 0.55f, -9f, -h * 0.75f) }
            else -> { moveTo(-6.5f, -8f); lineTo(-6.5f, -h + 8) }
        }
    }
    canvas.drawPath(shine, strokePaint(3.2f, 0x8CFFFFFF.toInt()))
    if (shape == RocketShape.CLASSIC || shape == RocketShape.BOTTLE) {
        val nose = Path().apply {
            if (shape == RocketShape.BOTTLE) {
                moveTo(-16f, -h + 0.5f)
                lineTo(-1.5f, -h - 25)
                quadTo(0f, -h - 27, 1.5f, -h - 25)
                lineTo(16f, -h + 0.5f)
            } else {
                moveTo(-12.2f, -h + 0.5f)
                quadTo(-11.2f, -h - 15.6f, 0f, -h - 24)
                quadTo(11.2f, -h - 15.6f, 12.2f, -h + 0.5f)
            }
            close()
        }
        canvas.drawPath(nose, fill(palette.c))
        canvas.withClip(nose) { drawRect(4f, -h - 30, 24f, -h + 4, fill(shade)) }
    }
    if (shape == RocketShape.HAT || shape == RocketShape.BOTTLE) {
        // Scalloped trim, as on the wordmark's hat.
        val hat = shape == RocketShape.HAT
        val bumps = if (hat) 8 else 6
        for (index in 0..bumps) {
            val k = index * 2f / bumps - 1
            canvas.drawCircle(
                k * if (hat) 19 else 14,
                (if (hat) 0f else -h) + (1 - k * k) * if (hat) 2.5f else 1f,
                if (hat) 4f else 2.8f,
                fill(if (rocket.color == RocketColor.WHITE) Ink.Mist else Ink.Snow),
            )
        }
    }
    if (shape == RocketShape.HAT) {
        for (index in 0 until 9) {
            val angle = index / 9f * TAU
            canvas.drawCircle(cos(angle) * 5.4f, -h - 18 + sin(angle) * 5.4f, 2.6f, fill(palette.c))
        }
        canvas.drawCircle(0f, -h - 18, 6f, fill(palette.c))
        canvas.drawCircle(-2f, -h - 20, 1.7f, fill(0xB3FFFFFF.toInt()))
    }
}

/** The body as a picture, sharp up to [size] pixels per unit. */
internal class RocketPicture(rocket: Rocket, size: Float) {
    private val top = -rocket.length.body - ABOVE
    private val place = RectF(-HALF, top, HALF, BELOW)
    private val bitmap: Bitmap = createBitmap(ceil(HALF * 2 * size).toInt(), ceil((BELOW - top) * size).toInt())

    init {
        Canvas(bitmap).apply {
            scale(size, size)
            translate(HALF, -top)
            drawBody(this, rocket)
        }
    }

    fun draw(canvas: Canvas, paint: Paint) = canvas.drawBitmap(bitmap, null, place, paint)

    private companion object {
        // Room around the body for fins, the pompom and the bottle rocket's stick.
        const val HALF = 34f
        const val ABOVE = 30f
        const val BELOW = 62f
    }
}

private class Dot(val x: Float, val y: Float, val tone: Int, val size: Float = 1f)

private fun line(x1: Float, y1: Float, x2: Float, y2: Float, count: Int, tone: Int, size: Float = 1f) =
    List(count) { val k = it / (count - 1f); Dot(x1 + (x2 - x1) * k, y1 + (y2 - y1) * k, tone, size) }

private fun arc(x: Float, y: Float, rx: Float, ry: Float, from: Float, to: Float, count: Int, tone: Int, size: Float = 1f) =
    List(count) { val angle = from + (to - from) * it / (count - 1); Dot(x + cos(angle) * rx, y + sin(angle) * ry, tone, size) }

private fun heart(k: Float, count: Int, tone: Int) = List(count) {
    val angle = it * TAU / count
    Dot(
        k * 16 * sin(angle).pow(3) / 17,
        -k * (13 * cos(angle) - 5 * cos(2 * angle) - 2 * cos(3 * angle) - cos(4 * angle)) / 17,
        tone,
    )
}

private const val HALF_TURN = PI.toFloat()

/** An explosion's dots, sorted so that each color can be drawn at once. */
private class Figure(val dots: List<Dot>, val drawn: Boolean)

private val Figures: Map<RocketExplosion, Figure> by lazy {
    mapOf(
        RocketExplosion.BURST to Figure(
            listOf(14 to 0.38f, 26 to 0.7f, 40 to 1f).flatMapIndexed { ring, (count, radius) ->
                List(count) {
                    val angle = (it + noise(it + ring * 90) * 0.5f) / count * TAU
                    val reach = radius * (0.9f + noise(it + ring * 40) * 0.2f)
                    Dot(cos(angle) * reach, sin(angle) * reach, (it + ring) % 4)
                }
            },
            drawn = false,
        ),
        RocketExplosion.WILLOW to Figure(
            List(46) {
                val angle = -HALF_TURN / 2 + (noise(it) - 0.5f) * HALF_TURN * 1.5f
                val reach = 0.35f + noise(it + 60) * 0.65f
                Dot(cos(angle) * reach, sin(angle) * reach * 0.85f, if (it % 5 == 0) 0 else 3, 0.9f)
            },
            drawn = false,
        ),
        RocketExplosion.HEART to Figure(heart(1f, 46, 0) + heart(0.62f, 26, 1) + heart(0.28f, 10, 2), drawn = true),
        RocketExplosion.CAT to Figure(
            arc(0f, 0.12f, 0.86f, 0.72f, -0.62f, HALF_TURN + 0.62f, 44, 0) +
                arc(0f, 0.12f, 0.86f, 0.72f, -HALF_TURN / 2 - 0.42f, -HALF_TURN / 2 + 0.42f, 9, 0) +
                listOf(-1, 1).flatMap { line(it * 0.7f, -0.32f, it * 0.66f, -0.98f, 8, 0) + line(it * 0.6f, -0.9f, it * 0.32f, -0.56f, 6, 0) } +
                listOf(Dot(-0.34f, 0.02f, 3, 2.6f), Dot(0.34f, 0.02f, 3, 2.6f), Dot(0f, 0.27f, 2, 2f)) +
                listOf(-0.13f, 0.13f).flatMap { arc(it, 0.36f, 0.13f, 0.11f, 0f, HALF_TURN, 5, 1, 0.8f) } +
                listOf(-0.12f, 0.02f, 0.16f).flatMap { down ->
                    listOf(-1, 1).flatMap { line(it * 0.55f, 0.28f + down * 0.5f, it * 1.2f, 0.22f + down * 1.5f, 6, 1, 0.7f) }
                },
            drawn = true,
        ),
    )
}

/** Draws everything that moves. Keeps its paints and buffers, so a frame allocates next to nothing. Main thread only. */
internal class RocketBrush {
    private val fill = fillPaint()
    private val stroke = strokePaint()
    private val picture = Paint(Paint.FILTER_BITMAP_FLAG)
    private val flame = Path()
    private val star = starPath(1f)
    private val ribbon = FloatArray(4)
    private val lines = Array(4) { FloatArray(MOST_DOTS * 4) }
    private val counts = IntArray(4)
    private val glow: Bitmap by lazy {
        createBitmap(128, 128).also {
            val light = Paint().apply { shader = RadialGradient(64f, 64f, 64f, 0xFFFFFFFF.toInt(), 0x00FFFFFF, Shader.TileMode.CLAMP) }
            Canvas(it).drawRect(0f, 0f, 128f, 128f, light)
        }
    }
    private val glowPlace = RectF()

    fun rocket(canvas: Canvas, body: RocketPicture, x: Float, y: Float, scale: Float, t: Float, tilt: Float) = canvas.withSave {
        translate(x, y)
        rotate(tilt * 180 / HALF_TURN)
        scale(scale, scale)
        val reach = 15 + sin(t * 31) * 3 + sin(t * 47) * 2
        flame(this, 7f, reach + 5, Ink.Coral)
        flame(this, 5f, reach - 1, Ink.Spark)
        flame(this, 2.6f, reach - 7, -1)
        body.draw(this, picture)
    }

    /** The rocket on its own, without a flame. */
    fun still(canvas: Canvas, body: RocketPicture, x: Float, y: Float, scale: Float) = canvas.withSave {
        translate(x, y)
        scale(scale, scale)
        body.draw(this, picture)
    }

    private fun flame(canvas: Canvas, width: Float, length: Float, color: Int) {
        flame.rewind()
        flame.moveTo(-width, -1f)
        flame.quadTo(-width * 0.9f, length * 0.55f, 0f, length)
        flame.quadTo(width * 0.9f, length * 0.55f, width, -1f)
        canvas.drawPath(flame, fill.apply { this.color = color })
    }

    private fun Paint.tint(color: Int, alpha: Float) = apply {
        this.color = color
        this.alpha = (alpha.coerceIn(0f, 1f) * 255).toInt()
    }

    fun star(canvas: Canvas, x: Float, y: Float, radius: Float, color: Int, alpha: Float = 1f) {
        if (radius <= 0) return
        canvas.withSave {
            translate(x, y)
            scale(radius, radius)
            drawPath(star, fill.tint(color, alpha))
        }
    }

    /** Falls away below [x], [y] for [reach] units. [density] thins it out when many are in the air. */
    fun trail(canvas: Canvas, rocket: Rocket, x: Float, y: Float, scale: Float, t: Float, reach: Float, strength: Float = 1f, density: Float = 1f) {
        if (strength <= 0) return
        val palette = rocket.color.palette
        canvas.withSave {
            translate(x, y)
            scale(scale, scale)
            if (rocket.trail == RocketTrail.RIBBON) {
                for (side in 0..1) {
                    val turn = side * HALF_TURN
                    for (step in 0 until 30) {
                        val k = step / 30f
                        val next = k + 1.25f / 30
                        val twist = cos(k * reach * 0.045f - t * 5 + turn)
                        val color = if (twist > 0) (if (side == 1) palette.b else palette.a) else if (side == 1) palette.c else palette.dark
                        stroke.tint(color, strength * (1 - k).pow(0.8f)).strokeWidth = (1.4f + abs(twist) * 4.6f) * (1 - k * 0.5f)
                        ribbon[0] = sin(k * reach * 0.045f - t * 5 + turn) * (4 + k * 15)
                        ribbon[1] = 14 + k * reach
                        ribbon[2] = sin(next * reach * 0.045f - t * 5 + turn) * (4 + next * 15)
                        ribbon[3] = 14 + next * reach
                        drawLines(ribbon, stroke)
                    }
                }
                return@withSave
            }
            val most = when (rocket.trail) {
                RocketTrail.SPARKS -> 48
                RocketTrail.STARS -> 20
                else -> 18
            }
            for (index in 0 until (most * density).roundToInt()) {
                val k = (noise(index) + t * (0.75f + noise(index + 50) * 0.35f)) % 1
                val px = (noise(index + 99) - 0.5f) * 2 * (4 + k * 22) + sin(t * 3 + index) * 2 * k
                val py = 14 + k * reach
                val tone = palette.tones[index % 4]
                val alpha = strength * (1 - k) * min(1f, k * 14)
                when (rocket.trail) {
                    RocketTrail.STARS -> star(this, px, py, (4 + noise(index + 7) * 5) * (0.65f + 0.35f * sin(t * 9 + index * 2)), tone, alpha)
                    RocketTrail.BUBBLES -> {
                        val radius = 2.4f + k * 6.5f * (0.5f + noise(index + 3))
                        if (index % 3 == 0) drawCircle(px, py, radius, fill.tint(tone, alpha))
                        else drawCircle(px, py, radius, stroke.tint(tone, alpha).apply { strokeWidth = 1.5f })
                    }
                    else -> {
                        val width = 1.2f + noise(index + 5) * 1.6f
                        drawRect(px - width / 2, py, px + width / 2, py + 5 + noise(index) * 9, fill.tint(if (index % 3 == 0) tone else Ink.Spark, alpha))
                    }
                }
            }
        }
    }

    fun explosion(canvas: Canvas, explosion: RocketExplosion, color: RocketColor, x: Float, y: Float, radius: Float, age: Float) {
        val total = explosion.seconds
        if (age < 0 || age > total) return
        val tones = color.palette.tones
        val shape = Figures.getValue(explosion)
        val drawn = shape.drawn
        val willow = explosion == RocketExplosion.WILLOW
        fun reach(time: Float) = 1 - exp(-(if (drawn) 4.2f else 3f) * maxOf(0f, time))
        fun drop(time: Float) = when {
            willow -> 0.2f * time * time
            drawn -> 0.05f * maxOf(0f, time - 1.7f).pow(2)
            else -> 0.07f * time * time
        }

        if (age < 0.7f) {
            picture.alpha = (0.12f * (1 - age / 0.7f) * 255).toInt()
            glow(canvas, x, y, radius * 3)
        }
        if (age < 0.35f) {
            picture.alpha = (0.85f * (1 - age / 0.35f) * 255).toInt()
            glow(canvas, x, y, radius * 0.8f)
        }
        picture.alpha = 255

        val size = maxOf(1.5f, radius * 0.019f)
        val tail = if (drawn) 0.16f * exp(-age * 1.5f) else if (willow) 0.75f else 0.26f
        val visible = min(1f, (total * 0.92f - age) / (total * 0.35f))
        if (visible > 0 && tail * radius > 4) {
            for (piece in 0 until 3) {
                val from = age - tail * piece / 3
                val to = age - tail * (piece + 1) / 3
                val out = reach(from)
                val back = reach(to)
                val down = drop(maxOf(0f, from))
                val up = drop(maxOf(0f, to))
                counts.fill(0)
                for (dot in shape.dots) {
                    val line = lines[dot.tone]
                    val at = counts[dot.tone]
                    line[at] = x + dot.x * out * radius
                    line[at + 1] = y + (dot.y * out + down) * radius
                    line[at + 2] = x + dot.x * back * radius
                    line[at + 3] = y + (dot.y * back + up) * radius
                    counts[dot.tone] = at + 4
                }
                for (tone in 0 until 4) {
                    if (counts[tone] == 0) continue
                    stroke.tint(tones[tone], visible * 0.5f * (1 - piece / 3.5f)).strokeWidth = size * 0.9f
                    canvas.drawLines(lines[tone], 0, counts[tone], stroke)
                }
            }
        }

        val out = reach(age)
        val down = drop(age)
        val scatter = if (drawn) maxOf(0f, age - 2) * 0.2f else 0f
        shape.dots.forEachIndexed { index, dot ->
            val end = total * (0.82f + noise(index + 5) * 0.18f)
            val fade = min(1f, (end - age) / (total * 0.35f))
            if (fade <= 0) return@forEachIndexed
            val alpha = fade * if (age > total * 0.55f) 0.55f + 0.45f * sin(age * 26 + index * 1.7f) else 1f
            val dotX = x + (dot.x * out + (noise(index) - 0.5f) * scatter) * radius
            val dotY = y + (dot.y * out + down) * radius
            if (index % 4 == 0 && !drawn) {
                star(canvas, dotX, dotY, size * dot.size * 2.8f, tones[dot.tone], alpha)
            } else {
                canvas.drawCircle(dotX, dotY, size * dot.size * 2.1f, fill.tint(tones[dot.tone], alpha * 0.18f))
                canvas.drawCircle(dotX, dotY, size * dot.size, fill.tint(tones[dot.tone], alpha))
            }
        }
    }

    private fun glow(canvas: Canvas, x: Float, y: Float, radius: Float) {
        glowPlace.set(x - radius, y - radius, x + radius, y + radius)
        canvas.drawBitmap(glow, null, glowPlace, picture)
    }

    private companion object {
        const val MOST_DOTS = 130
    }
}
