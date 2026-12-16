package cc.ysocial.android.ui.theme

import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import cc.ysocial.android.R

@OptIn(ExperimentalTextApi::class)
fun variableFont(font: Int, weight: Int, style: FontStyle = FontStyle.Normal) =
    Font(font, FontWeight(weight), style, variationSettings = FontVariation.Settings(FontVariation.weight(weight)))

val Inter = FontFamily((100..900 step 50).map { variableFont(R.font.inter, it) })

val SourceSans = FontFamily(
    (200..900 step 50).map { variableFont(R.font.source_sans_3, it) } +
        (200..900 step 50).map { variableFont(R.font.source_sans_3_italic, it, FontStyle.Italic) },
)
