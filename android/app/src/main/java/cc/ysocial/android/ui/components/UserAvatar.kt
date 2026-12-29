package cc.ysocial.android.ui.components

import androidx.compose.runtime.remember
import coil3.request.ImageRequest
import coil3.compose.LocalPlatformContext
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import cc.ysocial.android.BuildConfig
import cc.ysocial.shared.network.MediaUrl
import coil3.compose.AsyncImage
import cc.ysocial.android.celebrations.LocalOwnPicture
import cc.ysocial.android.celebrations.festiveHat

/**
 * A user's profile picture in the web's 30% rounded square. [url] is the API's `avatarUrl`; the
 * default avatar shows while it loads, and stays when there's none or it can't be loaded.
 *
 * The viewer's own wears a hat in December, recognised by [userId] or else by its picture; with
 * [hat] anyone's does, or nobody's.
 */
@Composable
fun UserAvatar(
    url: String?,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(30),
    hat: Boolean? = null,
    userId: String? = null,
    name: String? = null,
) {
    val resolved = MediaUrl.resolve(BuildConfig.API_URL, url)
    val wearsHat = hat ?: LocalOwnPicture.current?.isOf(userId, resolved) ?: false
    val initials = name?.trim()?.take(2)?.takeIf { it.isNotEmpty() }
    BoxWithConstraints(modifier = (if (wearsHat) modifier.festiveHat() else modifier).clip(shape)) {
        if (initials != null) {
            val fontSize = with(LocalDensity.current) { (maxWidth * 0.42f).toSp() }
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                Text(
                    text = initials,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = LocalTextStyle.current.copy(
                        fontSize = fontSize,
                        lineHeight = fontSize,
                        letterSpacing = 0.sp,
                        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
                    ),
                    maxLines = 1,
                )
            }
        } else {
            DefaultAvatar(modifier = Modifier.fillMaxSize())
        }
        if (resolved != null) {
            val context = LocalPlatformContext.current
            val request = remember(resolved) {
                ImageRequest.Builder(context).data(resolved).size(AVATAR_PX).memoryCacheKey("avatar:$resolved").placeholderMemoryCacheKey("avatar:$resolved").build()
            }
            AsyncImage(
                model = request,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Box(Modifier.fillMaxSize().border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f), shape))
    }
}

private const val AVATAR_PX = 256
