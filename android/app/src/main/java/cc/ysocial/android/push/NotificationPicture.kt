package cc.ysocial.android.push

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import androidx.core.graphics.createBitmap
import cc.ysocial.android.BuildConfig
import cc.ysocial.shared.network.MediaUrl
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap

internal object NotificationPicture {
    private const val SIZE = 192

    suspend fun of(context: Context, avatars: List<String?>): Bitmap? {
        val urls = avatars.mapNotNull { MediaUrl.resolve(BuildConfig.API_URL, it) }.take(2)
        if (urls.isEmpty()) return null
        val loader = SingletonImageLoader.get(context)
        val pictures = urls.mapNotNull { url ->
            val request = ImageRequest.Builder(context).data(url).size(SIZE).allowHardware(false).build()
            (loader.execute(request) as? SuccessResult)?.image?.toBitmap(SIZE, SIZE)
        }
        if (pictures.isEmpty()) return null
        val out = createBitmap(SIZE, SIZE)
        val canvas = Canvas(out)
        if (pictures.size == 1) {
            canvas.round(pictures[0], 0f, 0f, SIZE.toFloat())
        } else {
            val small = SIZE * 0.68f
            canvas.round(pictures[0], 0f, 0f, small)
            val cut = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }
            canvas.drawCircle(SIZE - small / 2, SIZE - small / 2, small / 2 + SIZE * 0.04f, cut)
            canvas.round(pictures[1], SIZE - small, SIZE - small, small)
        }
        return out
    }

    private fun Canvas.round(picture: Bitmap, left: Float, top: Float, size: Float) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            shader = BitmapShader(picture, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(Matrix().apply {
                    setScale(size / picture.width, size / picture.height)
                    postTranslate(left, top)
                })
            }
        }
        drawCircle(left + size / 2, top + size / 2, size / 2, paint)
    }
}
