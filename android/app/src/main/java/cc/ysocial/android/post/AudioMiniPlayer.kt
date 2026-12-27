package cc.ysocial.android.post

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cc.ysocial.android.R
import cc.ysocial.android.ui.components.clock
import cc.ysocial.android.ui.theme.VoiceGreen
import com.composables.icons.lucide.R as LucideR

@Composable
internal fun AudioMiniPlayer(audio: PostAudioPlayer, openPostId: String?, onOpenPost: (String) -> Unit, modifier: Modifier = Modifier) {
    val track = audio.track
    val visible = track != null && track.postId != openPostId
    val last = remember { mutableStateOf(track) }
    SideEffect { if (track != null) last.value = track }
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + slideInVertically { it / 2 },
        exit = fadeOut() + slideOutVertically { it / 2 },
        modifier = modifier,
    ) {
        val shown = track ?: last.value ?: return@AnimatedVisibility
        MiniPlayerCard(audio, shown, onOpenPost)
    }
}

@Composable
private fun MiniPlayerCard(audio: PostAudioPlayer, track: AudioTrack, onOpenPost: (String) -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val busy = audio.playing || audio.preparing
    val duration = audio.durationMs
    val progress = if (duration > 0) (audio.positionMs.toFloat() / duration).coerceIn(0f, 1f) else 0f
    val toggleLabel = stringResource(if (busy) R.string.audio_pause else R.string.audio_play)
    Surface(
        color = colors.surfaceContainer,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, colors.outlineVariant),
        shadowElevation = 8.dp,
        modifier = Modifier.padding(horizontal = 16.dp).widthIn(max = 384.dp).fillMaxWidth(),
    ) {
        Column {
            Row(
                Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(colors.onSurface.copy(alpha = 0.1f))
                        .clickable { if (busy) audio.pause() else audio.resumeCurrent() }
                        .semantics {
                            role = Role.Button
                            contentDescription = toggleLabel
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    FilledPlayPause(busy, colors.onSurface, Modifier.size(16.dp))
                }
                Row(
                    Modifier.weight(1f).clickable { onOpenPost(track.postId) }.padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        track.label(context),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    val position = clock((audio.positionMs / 1000).toInt())
                    Text(
                        if (duration > 0) "$position / ${clock(((duration + 999) / 1000).toInt())}" else position,
                        style = TextStyle(fontSize = 12.sp, fontFeatureSettings = "tnum"),
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                IconButton(onClick = audio::stop) {
                    Icon(painterResource(LucideR.drawable.lucide_ic_x), stringResource(R.string.audio_close_player), Modifier.size(18.dp), tint = colors.onSurfaceVariant)
                }
            }
            Box(Modifier.fillMaxWidth().height(2.dp).background(colors.surfaceVariant)) {
                Box(Modifier.fillMaxWidth(progress).height(2.dp).background(VoiceGreen))
            }
        }
    }
}
