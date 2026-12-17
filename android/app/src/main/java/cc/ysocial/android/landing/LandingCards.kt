package cc.ysocial.android.landing

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cc.ysocial.android.BuildConfig
import cc.ysocial.android.R
import com.composables.icons.lucide.R as LucideR
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.delay

private val Faces = listOf(R.drawable.landing_face1, R.drawable.landing_face2, R.drawable.landing_face3, R.drawable.landing_face4)
private val CardShape = RoundedCornerShape(26.dp)
private const val StepMillis = 4200

internal const val GITHUB_URL = "https://github.com/ysocialoss"

internal fun waveHeights(count: Int, seed: Float = 0.9f) = List(count) { 30 + (abs(sin(it * seed)) * 70).roundToInt() }

@Composable
fun FlipChoice(
    modifier: Modifier = Modifier,
    track: Color = Color.Black.copy(alpha = 0.1f),
    on: Color = Color.White,
    onText: Color = Color.Unspecified,
    offText: Color = Color.Unspecified,
) {
    var selected by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1600)
            selected = 1 - selected
        }
    }
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(track).padding(5.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        listOf(R.string.landing_choice_latest, R.string.landing_choice_for_you).forEachIndexed { index, label ->
            val background by animateColorAsState(if (index == selected) on else Color.Transparent, tween(300), label = "FlipChoice")
            Text(
                stringResource(label),
                modifier = Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(background).padding(9.dp),
                style = TextStyle(fontWeight = FontWeight.Bold, fontSize = 15.sp),
                color = if (index == selected) onText else offText,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
fun SpeakingWave(count: Int, color: Color, modifier: Modifier = Modifier) {
    val heights = remember(count) { waveHeights(count) }
    val transition = rememberInfiniteTransition(label = "SpeakingWave")
    val phase by transition.animateFloat(0f, 1f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse), label = "SpeakingWavePhase")
    Row(modifier.height(32.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        heights.forEachIndexed { index, height ->
            val offset = ((index * 137) % 900) / 900f
            val t = (phase + offset) % 1f
            val scale = 0.25f + 0.75f * sin(t * Math.PI.toFloat())
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight(height / 100f)
                    .graphicsLayer { scaleY = scale }
                    .clip(RoundedCornerShape(2.dp))
                    .background(color),
            )
        }
    }
}

@Composable
fun FaceStack(ring: Color, modifier: Modifier = Modifier, size: Int = 36) {
    Row(modifier) {
        Faces.forEachIndexed { index, face ->
            Image(
                painterResource(face),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .offset(x = (-10 * index).dp)
                    .size(size.dp)
                    .border(3.dp, ring, RoundedCornerShape(30))
                    .padding(1.5.dp)
                    .clip(RoundedCornerShape(30)),
            )
        }
    }
}

private class Step(@StringRes val title: Int, @StringRes val text: Int, val visual: @Composable () -> Unit)

@Composable
fun Stepper(modifier: Modifier = Modifier) {
    val steps = remember {
        listOf(
            Step(R.string.landing_step_yours, R.string.landing_step_yours_text) {
                FlipChoice(Modifier.padding(top = 16.dp), track = Color(0xFFEEF0EE), on = Sticker.Brand, onText = Sticker.Forest, offText = Sticker.Ink)
            },
            Step(R.string.landing_step_talk, R.string.landing_step_talk_text) {
                Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(35.dp).clip(CircleShape).background(Sticker.Brand), contentAlignment = Alignment.Center) {
                        Box(
                            Modifier.size(13.dp, 14.dp).offset(x = 1.dp).drawBehind {
                                drawPath(
                                    Path().apply {
                                        moveTo(0f, 0f)
                                        lineTo(size.width, size.height / 2)
                                        lineTo(0f, size.height)
                                        close()
                                    },
                                    Sticker.Forest,
                                )
                            },
                        )
                    }
                    SpeakingWave(22, Color(0xFF22C55E), Modifier.weight(1f))
                }
            },
            Step(R.string.landing_step_homies, R.string.landing_step_homies_text) {
                FaceStack(Color.White, Modifier.padding(top = 16.dp), size = 42)
            },
        )
    }
    var step by remember { mutableIntStateOf(0) }
    var progress by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(step) {
        progress = 0f
        val start = System.nanoTime()
        while (progress < 1f) {
            delay(16)
            progress = ((System.nanoTime() - start) / 1_000_000f / StepMillis).coerceAtMost(1f)
        }
        step = (step + 1) % steps.size
    }
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier
            .widthIn(max = 300.dp)
            .shadow(22.dp, shape)
            .stickerCut(shape, Color.White, width = 5.dp)
            .padding(start = 19.dp, end = 19.dp, top = 12.dp, bottom = 20.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            steps.forEachIndexed { index, item ->
                val fill = when {
                    index < step -> 1f
                    index == step -> progress
                    else -> 0f
                }
                Box(
                    Modifier
                        .weight(1f)
                        .clickable(role = Role.Tab, onClickLabel = stringResource(item.title)) { step = index }
                        .padding(vertical = 8.dp, horizontal = 2.dp),
                ) {
                    Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(4.dp)).background(Color(0xFFE8E8E8))) {
                        Box(Modifier.fillMaxWidth(fill).height(4.dp).background(Sticker.Forest))
                    }
                }
            }
        }
        AnimatedContent(
            targetState = step,
            transitionSpec = {
                (fadeIn(tween(260, 160)) + slideInHorizontally(tween(600, 160, FastOutSlowInEasing)) { it / 10 }) togetherWith
                    (fadeOut(tween(140)) + slideOutHorizontally(tween(500)) { -it / 10 })
            },
            label = "Stepper",
            modifier = Modifier.padding(top = 14.dp),
        ) { index ->
            val item = steps[index]
            Column {
                Text(stringResource(item.title), style = display(30.sp, lineHeight = 0.95f), color = Sticker.Ink)
                Text(
                    stringResource(item.text),
                    style = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
                    color = Color(0xFF555555),
                    modifier = Modifier.padding(top = 7.dp),
                )
                item.visual()
            }
        }
    }
}

enum class Feature { Feed, Friends, Voice, Live, Community, Links, Slop, Data }

@Composable
fun FeatureCard(feature: Feature, tilt: Float, modifier: Modifier = Modifier) {
    val uri = LocalUriHandler.current
    val site = BuildConfig.API_URL.trimEnd('/')
    when (feature) {
        Feature.Feed -> ToneCard(Sticker.Sky, Color(0xFF08263A), R.string.landing_feed_title, R.string.landing_feed_text, tilt, modifier) {
            FlipChoice(Modifier.padding(top = 16.dp))
        }
        Feature.Friends -> ToneCard(Sticker.Ink, Color(0xFFF5F5F3), R.string.landing_friends_title, R.string.landing_friends_text, tilt, modifier) {
            CardRow(LucideR.drawable.lucide_ic_users, stringResource(R.string.landing_friends_row))
        }
        Feature.Voice -> ToneCard(Sticker.Brand, Sticker.Forest, R.string.landing_voice_title, R.string.landing_voice_text, tilt, modifier) {
            SpeakingWave(28, Sticker.Forest, Modifier.padding(top = 16.dp).height(42.dp))
        }
        Feature.Live -> ToneCard(
            Color.Unspecified,
            Color.White,
            R.string.landing_live_title,
            R.string.landing_live_text,
            tilt,
            modifier,
            brush = Brush.linearGradient(listOf(Color(0xFF166534), Color(0xFF0A2514), Color(0xFF0A0A0A))),
        ) {
            Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                FaceStack(Color(0xFF0A2514))
                Text(stringResource(R.string.landing_live_row), fontWeight = FontWeight.Bold, color = Color.White)
            }
        }
        Feature.Community -> Box(modifier.padding(top = 40.dp)) {
            ToneCard(Sticker.Cream, Color(0xFF241D16), R.string.landing_community_title, R.string.landing_community_text, tilt, Modifier, topPadding = 40) {
                Row(
                    Modifier.padding(top = 16.dp).clickable(role = Role.Button) { uri.openUri(GITHUB_URL) },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(stringResource(R.string.landing_community_link), fontWeight = FontWeight.Bold, textDecoration = TextDecoration.Underline, color = Color(0xFF241D16))
                    Icon(painterResource(LucideR.drawable.lucide_ic_arrow_right), null, Modifier.size(18.dp), tint = Color(0xFF241D16))
                }
            }
            Text(
                "\u201C",
                style = display(144.sp, lineHeight = 1f, spacing = 0f),
                color = Sticker.Brand,
                modifier = Modifier.align(Alignment.TopCenter).offset(x = (-120).dp, y = (-44).dp).graphicsLayer { rotationZ = tilt },
            )
        }
        Feature.Links -> ToneCard(Sticker.Pink, Color(0xFF3A0A22), R.string.landing_links_title, R.string.landing_links_text, tilt, modifier) {
            Chips(listOf("Discord", "Spotify", "Steam", "Twitch", "GitHub", "Apple Music", stringResource(R.string.landing_links_more)), Color(0xFF3A0A22))
        }
        Feature.Slop -> ToneCard(Sticker.Forest, Color.White, R.string.landing_slop_title, R.string.landing_slop_text, tilt, modifier, titleColor = Sticker.Brand, echo = true) {}
        Feature.Data -> ToneCard(Color.White, Sticker.Ink, R.string.landing_data_title, R.string.landing_data_text, tilt, modifier) {
            CardRow(LucideR.drawable.lucide_ic_shield_check, stringResource(R.string.landing_data_link)) { uri.openUri("$site/legal/privacy?lang=en") }
        }
    }
}

@Composable
private fun ToneCard(
    fill: Color,
    content: Color,
    @StringRes title: Int,
    @StringRes text: Int,
    tilt: Float,
    modifier: Modifier = Modifier,
    brush: Brush? = null,
    titleColor: Color = content,
    echo: Boolean = false,
    topPadding: Int = 22,
    extra: @Composable () -> Unit,
) {
    Column(
        modifier
            .widthIn(max = 352.dp)
            .fillMaxWidth()
            .graphicsLayer { rotationZ = tilt }
            .shadow(22.dp, CardShape)
            .stickerCut(CardShape, if (brush == null) fill else Color.Transparent, width = 5.dp)
            .then(if (brush != null) Modifier.background(brush, CardShape) else Modifier)
            .then(if (echo) Modifier.echoBackground() else Modifier)
            .padding(start = 22.dp, end = 22.dp, top = topPadding.dp, bottom = 22.dp),
    ) {
        Text(stringResource(title), style = display(28.sp), color = titleColor)
        Text(
            stringResource(text),
            style = TextStyle(fontSize = 15.sp, lineHeight = 22.sp),
            color = content,
            modifier = Modifier.padding(top = 11.dp),
        )
        CompositionLocalProvider(LocalContentColor provides content) { extra() }
    }
}

@Composable
private fun CardRow(@DrawableRes icon: Int, text: String, onClick: (() -> Unit)? = null) {
    Row(
        Modifier.padding(top = 16.dp).then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(painterResource(icon), null, Modifier.size(18.dp))
        Text(text, fontWeight = FontWeight.Bold)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Chips(names: List<String>, color: Color) {
    FlowRow(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        names.forEach { name ->
            Text(
                name,
                modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(Color.Black.copy(alpha = 0.07f)).padding(horizontal = 10.dp, vertical = 5.dp),
                style = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 13.sp),
                color = color,
            )
        }
    }
}

private fun Modifier.echoBackground() = clipToBounds().drawBehind {
    val paint = android.graphics.Paint().apply {
        isAntiAlias = true
        style = android.graphics.Paint.Style.STROKE
        strokeWidth = 1.5.dp.toPx()
        color = android.graphics.Color.argb(77, 22, 219, 101)
        textSize = 54.sp.toPx()
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }
    drawContext.canvas.nativeCanvas.apply {
        save()
        rotate(-12f, size.width / 2, size.height / 2)
        var y = -size.height * 0.4f
        while (y < size.height * 1.4f) {
            drawText("SAY WHY", -size.width * 0.3f, y, paint)
            drawText("SAY WHY", size.width * 0.55f, y + 24.dp.toPx(), paint)
            y += 50.dp.toPx()
        }
        restore()
    }
}
