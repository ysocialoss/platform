package cc.ysocial.android.newyear

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.vector.PathParser

/** The colors of the New Year's Eve wordmark. */
internal object Ink {
    const val Green = 0xFF16DB65.toInt()
    const val Forest = 0xFF0F6B39.toInt()
    const val Gold = 0xFFF5C451.toInt()
    const val Amber = 0xFFD99A1E.toInt()
    const val Coral = 0xFFFF6F61.toInt()
    const val Brick = 0xFFD9534A.toInt()
    const val Pink = 0xFFFF9DB0.toInt()
    const val Snow = 0xFFF4FBF5.toInt()
    const val Mist = 0xFFCFE5D6.toInt()
    const val Spark = 0xFFFFE08A.toInt()
}

internal fun fillPaint(color: Int = 0) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }

internal fun strokePaint(width: Float = 1f, color: Int = 0) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
    strokeCap = Paint.Cap.ROUND
    strokeJoin = Paint.Join.ROUND
    strokeWidth = width
    this.color = color
}

internal fun starPath(radius: Float) = Path().apply {
    val waist = radius * 0.12f
    moveTo(0f, -radius)
    quadTo(waist, -waist, radius, 0f)
    quadTo(waist, waist, 0f, radius)
    quadTo(-waist, waist, -radius, 0f)
    quadTo(-waist, -waist, 0f, -radius)
    close()
}

private class Shape(val path: Path, val color: Int, val stroke: Float? = null)

private fun ribbon(x: Float, y: Float, vararg parts: Pair<String, Int>) = parts.map { (data, color) ->
    Shape(PathParser().parsePathString(data).toPath().asAndroidPath().apply { offset(-x, -y) }, color)
}

private val CoralRibbon = ribbon(
    354f, 98f,
    "M336.317 111.129C336.817 98.8144 342.763 94.1216 349.131 99.3136L349.719 105.094C344.105 101.577 341.509 104.761 341.177 112.97L336.317 111.129Z" to Ink.Coral,
    "M349.131 99.3137C355.499 104.506 359.604 104.672 362.2 101.488L362.788 107.268C358.517 111.207 353.657 109.365 349.719 105.094L349.131 99.3137Z" to Ink.Brick,
    "M362.2 101.488C364.041 96.6288 363.62 86.744 371.075 85.4016L371.663 91.1816C365.883 91.7696 367.059 103.33 362.788 107.268L362.2 101.488Z" to Ink.Coral,
)
private val GreenRibbon = ribbon(
    414f, 78f,
    "M409.63 93.3105C403.604 85.5071 404.835 79.5733 411.407 79.4805L414.74 82.7204C409.491 83.4518 409.538 86.738 413.555 91.9403L409.63 93.3105Z" to Ink.Green,
    "M411.407 79.4804C417.98 79.3877 420.581 77.3788 420.534 74.0926L423.867 77.3324C423.275 81.9424 419.35 83.3126 414.74 82.7203L411.407 79.4804Z" to Ink.Forest,
    "M420.534 74.0926C419.164 70.1677 413.823 64.3267 417.701 59.6704L421.034 62.9102C417.794 66.2428 424.459 72.7224 423.867 77.3324L420.534 74.0926Z" to Ink.Green,
)
private val GoldRibbon = ribbon(
    455f, 126f,
    "M435.036 131.446C438.706 119.68 445.664 116.686 450.471 123.349L449.543 129.085C445.031 124.235 441.7 126.638 439.253 134.482L435.036 131.446Z" to Ink.Gold,
    "M450.471 123.349C455.279 130.013 459.2 131.236 462.532 128.832L461.604 134.567C456.459 137.266 452.242 134.23 449.543 129.085L450.471 123.349Z" to Ink.Amber,
    "M462.532 128.832C465.569 124.615 467.72 114.958 475.268 115.591L474.34 121.326C468.605 120.398 466.749 131.869 461.604 134.567L462.532 128.832Z" to Ink.Gold,
)
private val PinkRibbon = ribbon(
    437f, 179f,
    "M439.186 165.623C445.571 169.821 446.166 174.479 441.374 176.206L438.114 174.672C441.776 172.812 440.912 170.416 436.656 167.617L439.186 165.623Z" to Ink.Pink,
    "M441.373 176.206C436.581 177.932 435.182 180.06 436.045 182.457L432.785 180.923C432.056 177.396 434.586 175.402 438.114 174.672L441.373 176.206Z" to Ink.Coral,
    "M436.045 182.457C438.039 184.987 443.427 187.919 441.76 192.31L438.5 190.777C440.033 187.517 433.514 184.451 432.785 180.923L436.045 182.457Z" to Ink.Pink,
)

private fun block(a: Int, b: Int) = listOf(
    Shape(Path().apply { addRect(-7.5f, -5f, 0.5f, 5f, Path.Direction.CW) }, a),
    Shape(Path().apply { addRect(0f, -5f, 7.5f, 5f, Path.Direction.CW) }, b),
)

private fun triangle(color: Int) = listOf(
    Shape(Path().apply { moveTo(-5.3f, 4.3f); lineTo(0f, -5.4f); lineTo(5.8f, 4.3f); close() }, color),
)

private fun squiggle(color: Int) = listOf(
    Shape(
        Path().apply {
            moveTo(-9f, 0f)
            cubicTo(-8f, 5f, -5f, 5f, -3f, 0f)
            cubicTo(-2f, 5f, 1f, 5f, 3f, 0f)
            cubicTo(4f, -5f, 7f, -5f, 9f, 0f)
        },
        color,
        stroke = 1.5f,
    ),
)

private fun dot(color: Int, radius: Float = 3f) = listOf(Shape(Path().apply { addCircle(0f, 0f, radius, Path.Direction.CW) }, color))
private fun ring(color: Int) = listOf(Shape(Path().apply { addCircle(0f, 0f, 3.4f, Path.Direction.CW) }, color, stroke = 1.1f))
private val Sparkle = listOf(Shape(starPath(7.5f), Ink.Spark))

private val Kinds = listOf(
    CoralRibbon, block(Ink.Gold, Ink.Amber), triangle(Ink.Green), dot(Ink.Coral), Sparkle, squiggle(Ink.Gold),
    block(Ink.Pink, Ink.Coral), GreenRibbon, triangle(Ink.Pink), ring(Ink.Gold), dot(Ink.Green, 2.4f),
    block(Ink.Green, Ink.Forest), GoldRibbon, dot(Ink.Gold, 2.6f), squiggle(Ink.Green), triangle(Ink.Gold),
    block(Ink.Snow, Ink.Mist), ring(Ink.Pink), Sparkle, block(Ink.Coral, Ink.Brick), PinkRibbon, dot(Ink.Pink, 3.4f),
    triangle(Ink.Coral),
)
internal val ConfettiKinds get() = Kinds.size

/** The confetti of the New Year's Eve wordmark, piece by piece. */
internal class ConfettiBrush {
    private val fill = fillPaint()
    private val stroke = strokePaint()

    fun draw(canvas: Canvas, kind: Int, x: Float, y: Float, scale: Float, degrees: Float, flip: Float = 1f, alpha: Float = 1f) {
        canvas.save()
        canvas.translate(x, y)
        canvas.rotate(degrees)
        canvas.scale(scale, scale * flip)
        Kinds[kind % Kinds.size].forEach { shape ->
            val paint = if (shape.stroke == null) fill else stroke.apply { strokeWidth = shape.stroke }
            paint.color = shape.color
            paint.alpha = (alpha * 255).toInt()
            canvas.drawPath(shape.path, paint)
        }
        canvas.restore()
    }
}
