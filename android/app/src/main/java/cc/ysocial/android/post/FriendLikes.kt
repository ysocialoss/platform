package cc.ysocial.android.post

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cc.ysocial.android.R
import cc.ysocial.android.ui.components.UserAvatar
import java.text.NumberFormat

private val LikerSize = 16.dp
private val LikerRing = 2.dp
private val LikerOverlap = 6.dp

@Composable
internal fun FriendLikes(post: Post, modifier: Modifier = Modifier) {
    val openProfile = LocalOpenProfile.current
    val background = MaterialTheme.colorScheme.background
    val ring = Modifier.background(background, CircleShape).padding(LikerRing)
    val extra = extraFriendLikes(post.friendLikes, post.friendLikers.size)
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(-(LikerOverlap + LikerRing * 2))) {
            post.friendLikers.forEach { liker ->
                val label = "${liker.displayName}, @${liker.handle}"
                Box(ring) {
                    UserAvatar(
                        url = liker.avatarUrl,
                        modifier = Modifier
                            .size(LikerSize)
                            .clip(CircleShape)
                            .then(if (openProfile != null) Modifier.clickable { openProfile(liker.handle) } else Modifier)
                            .semantics { contentDescription = label },
                        shape = CircleShape,
                        userId = liker.id,
                        name = liker.displayName.ifBlank { liker.handle },
                    )
                }
            }
            if (extra > 0) {
                Box(ring) {
                    Box(
                        Modifier
                            .defaultMinSize(minWidth = LikerSize, minHeight = LikerSize)
                            .background(MaterialTheme.colorScheme.onBackground, CircleShape)
                            .padding(horizontal = 2.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("+$extra", color = background, style = MaterialTheme.typography.labelSmall, fontSize = 8.sp, lineHeight = 8.sp)
                    }
                }
            }
        }
        Text(
            text = pluralStringResource(R.plurals.friends_liked_post, post.friendLikes, NumberFormat.getIntegerInstance().format(post.friendLikes)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

internal fun extraFriendLikes(total: Int, shown: Int): Int = (total - shown).coerceAtLeast(0)
