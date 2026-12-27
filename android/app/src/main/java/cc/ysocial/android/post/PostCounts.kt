package cc.ysocial.android.post

import android.icu.text.CompactDecimalFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp
import cc.ysocial.android.R
import cc.ysocial.android.ui.theme.LikeRed
import cc.ysocial.android.ui.theme.RepostGreen
import com.composables.icons.lucide.R as LucideR

@Composable
internal fun PostCounts(post: Post, modifier: Modifier = Modifier) {
    val state = LocalPostInteractions.current?.state(post) ?: post.loadedState
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Count(
            icon = if (state.liked) R.drawable.ic_heart_filled else LucideR.drawable.lucide_ic_heart,
            label = stringResource(R.string.like),
            count = state.likes,
            activeColor = LikeRed.takeIf { state.liked },
        )
        Count(LucideR.drawable.lucide_ic_message_circle, stringResource(R.string.reply), state.replies)
        Count(
            icon = LucideR.drawable.lucide_ic_repeat_2,
            label = stringResource(R.string.repost),
            count = state.reposts,
            activeColor = RepostGreen.takeIf { state.reposted },
        )
    }
}

@Composable
private fun Count(icon: Int, label: String, count: Int, activeColor: Color? = null) {
    val color = activeColor ?: MaterialTheme.colorScheme.onSurfaceVariant
    val locale = LocalConfiguration.current.locales[0]
    val format = remember(locale) { CompactDecimalFormat.getInstance(locale, CompactDecimalFormat.CompactStyle.SHORT) }
    val text = format.format(count.toLong())
    Row(
        Modifier.clearAndSetSemantics {
            contentDescription = "$label: $count"
            selected = activeColor != null
        },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(painterResource(icon), null, Modifier.size(14.dp), tint = color)
        Text(text, style = MaterialTheme.typography.bodySmall, color = color)
    }
}
