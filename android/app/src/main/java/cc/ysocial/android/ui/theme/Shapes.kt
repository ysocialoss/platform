package cc.ysocial.android.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

object Radius {
    val sm = 6.dp
    val md = 8.dp
    val lg = 10.dp
    val xl = 14.dp
    val xxl = 18.dp
    val xxxl = 22.dp
    val xxxxl = 26.dp
}

object Corners {
    val sm = RoundedCornerShape(Radius.sm)
    val md = RoundedCornerShape(Radius.md)
    val lg = RoundedCornerShape(Radius.lg)
    val xl = RoundedCornerShape(Radius.xl)
    val xxl = RoundedCornerShape(Radius.xxl)
    val xxxl = RoundedCornerShape(Radius.xxxl)
    val xxxxl = RoundedCornerShape(Radius.xxxxl)
}

val Shapes = Shapes(
    extraSmall = Corners.sm,
    small = Corners.md,
    medium = Corners.lg,
    large = Corners.xl,
    extraLarge = Corners.xl,
)
