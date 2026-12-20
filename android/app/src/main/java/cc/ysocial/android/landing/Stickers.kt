package cc.ysocial.android.landing

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import cc.ysocial.android.ui.theme.SourceSans

object Sticker {
    val Brand = Color(0xFF16DB65)
    val Forest = Color(0xFF0D2818)
    val Sky = Color(0xFF73C4FF)
    val Cream = Color(0xFFF3EEE4)
    val Pink = Color(0xFFFF8CC6)
    val Ink = Color(0xFF121212)
    val Cut = Color.White
    val LinkLight = Color(0xFF0F9D4A)
}

@Composable
internal fun isDark(): Boolean = MaterialTheme.colorScheme.background.luminance() < 0.5f

@Composable
internal fun stickerLink(): Color = if (isDark()) Sticker.Brand else Sticker.LinkLight

internal fun display(size: TextUnit, weight: Int = 900, lineHeight: Float = 0.92f, spacing: Float = -0.03f) = TextStyle(
    fontFamily = SourceSans,
    fontWeight = FontWeight(weight),
    fontSize = size,
    lineHeight = size * lineHeight,
    letterSpacing = spacing.em,
)

internal fun Modifier.stickerCut(shape: Shape, fill: Color, width: Dp = 3.dp, cut: Color = Sticker.Cut) =
    this.clip(shape).background(fill, shape).border(BorderStroke(width, cut), shape)

@Composable
internal fun Modifier.springPress(interaction: MutableInteractionSource): Modifier {
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) 0.96f else 1f,
        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "StickerPress",
    )
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

@Composable
fun StickerButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    large: Boolean = false,
    compact: Boolean = false,
    rotation: Float = -2f,
    fill: Color = Sticker.Brand,
    content: Color = Sticker.Forest,
    @DrawableRes trailingIcon: Int? = null,
    enabled: Boolean = true,
) {
    val interaction = remember { MutableInteractionSource() }
    val height = when {
        large -> 58.dp
        compact -> 38.dp
        else -> 44.dp
    }
    Row(
        modifier = modifier
            .graphicsLayer {
                rotationZ = rotation
                alpha = if (enabled) 1f else 0.55f
            }
            .springPress(interaction)
            .shadow(10.dp, CircleShape, ambientColor = Color.Black.copy(alpha = 0.3f), spotColor = Color.Black.copy(alpha = 0.3f))
            .stickerCut(CircleShape, fill)
            .clickable(interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .height(height)
            .padding(horizontal = if (large) 28.dp else if (compact) 16.dp else 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        Text(text, style = display(if (large) 20.sp else if (compact) 15.sp else 16.sp, weight = 750, lineHeight = 1f, spacing = 0f), color = content, maxLines = 1)
        if (trailingIcon != null) {
            Icon(painterResource(trailingIcon), null, Modifier.size(if (large) 22.dp else 18.dp), tint = content)
        }
    }
}

@Composable
fun StickerTag(
    text: String,
    @DrawableRes icon: Int,
    modifier: Modifier = Modifier,
    fill: Color = Sticker.Forest,
    content: Color = Sticker.Brand,
    shape: Shape = RoundedCornerShape(16.dp),
    onClick: (() -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .springPress(interaction)
            .shadow(8.dp, shape)
            .stickerCut(shape, fill, width = 5.dp)
            .then(if (onClick != null) Modifier.clickable(interaction, indication = null, role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(painterResource(icon), null, Modifier.size(20.dp), tint = content)
        Text(text, style = display(20.sp, lineHeight = 0.95f, spacing = -0.02f), color = content, maxLines = 1)
    }
}
