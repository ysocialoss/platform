package cc.ysocial.android.post

import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import cc.ysocial.android.BuildConfig
import cc.ysocial.android.R
import cc.ysocial.android.landing.Sticker
import cc.ysocial.android.landing.StickerButton
import cc.ysocial.android.landing.display
import cc.ysocial.android.landing.isDark
import cc.ysocial.android.landing.stickerCut
import com.composables.icons.lucide.R as LucideR
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class LoginPromptKind(@StringRes val title: Int, @StringRes val text: Int) {
    Like(R.string.login_like_title, R.string.login_like),
    Reply(R.string.login_reply_title, R.string.login_reply),
    Repost(R.string.login_repost_title, R.string.login_repost),
    Quote(R.string.login_quote_title, R.string.login_quote),
    Vote(R.string.login_vote_title, R.string.login_vote),
    Voice(R.string.login_voice_title, R.string.login_voice),
    Post(R.string.login_post_title, R.string.login_post),
    Follow(R.string.login_follow_title, R.string.login_follow),
    Login(R.string.login_login_title, R.string.login_login),
}

data class LoginPrompt(val kind: LoginPromptKind, val name: String? = null)

@Composable
fun LoginPromptDialog(prompt: LoginPrompt, onSignIn: () -> Unit, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val card = remember { Animatable(0f) }
    val hat = remember { Animatable(0f) }
    val tag = remember { Animatable(0f) }
    val bouncy = spring<Float>(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow)
    LaunchedEffect(Unit) {
        launch { card.animateTo(1f, bouncy) }
        launch {
            delay(160)
            hat.animateTo(1f, bouncy)
        }
        launch {
            delay(260)
            tag.animateTo(1f, bouncy)
        }
    }
    val closing = remember { booleanArrayOf(false) }
    fun close(then: () -> Unit) {
        if (closing[0]) return
        closing[0] = true
        scope.launch {
            listOf(card, hat, tag).map { async { it.animateTo(0f, tween(200)) } }.awaitAll()
            then()
        }
    }
    Dialog(
        onDismissRequest = { close(onDismiss) },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .clickable(remember { MutableInteractionSource() }, indication = null) { close(onDismiss) }
                .padding(start = 24.dp, end = 24.dp, top = 56.dp, bottom = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .widthIn(max = 432.dp)
                    .fillMaxWidth()
                    .graphicsLayer {
                        val t = card.value
                        val scale = 0.6f + 0.4f * t
                        scaleX = scale
                        scaleY = scale
                        rotationZ = -8f + 6.5f * t
                        alpha = t.coerceIn(0f, 1f)
                    },
            ) {
                PromptCard(prompt, onSignIn = { close(onSignIn) }, onLater = { close(onDismiss) })
                Image(
                    painterResource(R.drawable.sticker_hat_brand),
                    contentDescription = null,
                    modifier = Modifier
                        .offset(x = (-22).dp, y = (-45).dp)
                        .width(104.dp)
                        .graphicsLayer {
                            val t = hat.value.coerceAtLeast(0f)
                            scaleX = t
                            scaleY = t
                            rotationZ = -18f
                        },
                )
                Text(
                    stringResource(R.string.login_tag),
                    style = display(18.sp, lineHeight = 0.95f, spacing = -0.02f),
                    color = Color(0xFF08263A),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 10.dp, y = (-22).dp)
                        .graphicsLayer {
                            val t = tag.value.coerceAtLeast(0f)
                            scaleX = t
                            scaleY = t
                            rotationZ = 9f
                        }
                        .shadow(8.dp, TagShape)
                        .stickerCut(TagShape, Sticker.Sky, width = 5.dp)
                        .padding(horizontal = 15.dp, vertical = 10.dp),
                )
            }
        }
    }
}

private val TagShape = RoundedCornerShape(19.dp, 19.dp, 19.dp, 5.dp)
private val CardShape = RoundedCornerShape(32.dp)

@Composable
private fun PromptCard(prompt: LoginPrompt, onSignIn: () -> Unit, onLater: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val deck = if (isDark()) colors.onBackground.copy(alpha = 0.025f).compositeOver(colors.background) else colors.background
    val surface = colors.onBackground.copy(alpha = if (isDark()) 0.07f else 0.05f)
    val muted = colors.onSurfaceVariant
    Column(
        Modifier
            .fillMaxWidth()
            .shadow(32.dp, CardShape, ambientColor = Color.Black.copy(alpha = 0.6f), spotColor = Color.Black.copy(alpha = 0.6f))
            .stickerCut(CardShape, deck, width = 6.dp)
            .clickable(remember { MutableInteractionSource() }, indication = null) {}
            .padding(start = 21.dp, end = 21.dp, top = 35.dp, bottom = 22.dp),
    ) {
        Box(Modifier.fillMaxWidth()) {
            Text(
                prompt.name?.takeIf { prompt.kind == LoginPromptKind.Follow }
                    ?.let { stringResource(R.string.login_follow_named_title, it) }
                    ?: stringResource(prompt.kind.title),
                style = display(35.sp, lineHeight = 0.92f, spacing = -0.035f),
                color = colors.onBackground,
                modifier = Modifier.padding(top = 6.dp, end = 36.dp),
            )
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 6.dp, y = (-20).dp)
                    .size(35.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClickLabel = stringResource(R.string.close), onClick = onLater),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(LucideR.drawable.lucide_ic_x), stringResource(R.string.close), Modifier.size(18.dp), tint = muted)
            }
        }
        Text(
            stringResource(prompt.kind.text),
            style = TextStyle(fontSize = 16.sp, lineHeight = 23.sp),
            color = muted,
            modifier = Modifier.padding(top = 14.dp),
        )
        Row(Modifier.padding(top = 19.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Perk(LucideR.drawable.lucide_ic_sliders_horizontal, R.string.login_perk_feed, surface)
            Perk(LucideR.drawable.lucide_ic_mic, R.string.login_perk_voice, surface)
            Perk(LucideR.drawable.lucide_ic_users, R.string.login_perk_friends, surface)
        }
        StickerButton(
            stringResource(R.string.login_go),
            onSignIn,
            Modifier.fillMaxWidth().padding(top = 26.dp),
            large = true,
            rotation = 0f,
        )
        Text(
            stringResource(R.string.login_later),
            style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
            color = muted,
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .padding(top = 14.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onLater)
                .padding(horizontal = 13.dp, vertical = 6.dp),
        )
        Legal(muted)
    }
}

@Composable
private fun Perk(icon: Int, @StringRes label: Int, surface: Color) {
    Row(
        Modifier.clip(RoundedCornerShape(11.dp)).background(surface).padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(painterResource(icon), null, Modifier.size(15.dp))
        Text(stringResource(label), style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), maxLines = 1)
    }
}

@Composable
private fun Legal(color: Color) {
    val site = BuildConfig.API_URL.trimEnd('/')
    val links = TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline))
    val text = buildAnnotatedString {
        append(stringResource(R.string.login_legal_1))
        withLink(LinkAnnotation.Url("$site/legal/terms?lang=en", links)) { append(stringResource(R.string.login_legal_terms)) }
        append(stringResource(R.string.login_legal_2))
        withLink(LinkAnnotation.Url("$site/legal/privacy?lang=en", links)) { append(stringResource(R.string.login_legal_privacy)) }
        append(stringResource(R.string.login_legal_3))
        withLink(LinkAnnotation.Url("$site/legal/imprint?lang=en", links)) { append(stringResource(R.string.login_legal_imprint)) }
        append(".")
    }
    Text(text, style = TextStyle(fontSize = 12.sp, lineHeight = 18.sp), color = color, modifier = Modifier.padding(top = 18.dp))
}
