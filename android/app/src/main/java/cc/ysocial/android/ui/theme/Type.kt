package cc.ysocial.android.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private fun style(family: FontFamily, size: Int, line: Int, weight: FontWeight = FontWeight.Normal) = TextStyle(
    fontFamily = family,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = 0.sp,
)

val Typography = Typography(
    displayLarge = style(SourceSans, 48, 52, FontWeight.SemiBold),
    displayMedium = style(SourceSans, 36, 40, FontWeight.SemiBold),
    displaySmall = style(SourceSans, 30, 36, FontWeight.SemiBold),
    headlineLarge = style(SourceSans, 30, 36, FontWeight.SemiBold),
    headlineMedium = style(SourceSans, 24, 32, FontWeight.SemiBold),
    headlineSmall = style(SourceSans, 20, 28, FontWeight.SemiBold),
    titleLarge = style(Inter, 20, 28, FontWeight.SemiBold),
    titleMedium = style(Inter, 16, 24, FontWeight.Medium),
    titleSmall = style(Inter, 14, 20, FontWeight.Medium),
    bodyLarge = style(Inter, 16, 24),
    bodyMedium = style(Inter, 14, 20),
    bodySmall = style(Inter, 12, 16),
    labelLarge = style(Inter, 14, 20, FontWeight.Medium),
    labelMedium = style(Inter, 12, 16, FontWeight.Medium),
    labelSmall = style(Inter, 11, 16, FontWeight.Medium),
)
