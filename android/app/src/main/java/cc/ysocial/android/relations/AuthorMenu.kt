package cc.ysocial.android.relations

import androidx.compose.ui.Alignment
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.MaterialTheme
import cc.ysocial.android.ui.components.PopupMenu
import cc.ysocial.android.ui.components.ActionMenuItem
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import cc.ysocial.android.R
import cc.ysocial.android.post.LocalOpenProfile
import cc.ysocial.android.post.PostAuthor
import com.composables.icons.lucide.R as LucideR
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Tapping a post's author: someone the viewer doesn't follow yet gets a small menu, Follow or
 * Profile ([AuthorMenu], placed where it should open); anyone else's profile opens right away.
 */
@Stable
class AuthorTap internal constructor(
    internal val author: PostAuthor,
    internal val relations: RelationsController?,
    private val scope: CoroutineScope,
    internal val openProfile: () -> Unit,
) {
    internal var menuOpen by mutableStateOf(false)
    private var deciding: Job? = null

    fun tap() {
        if (relations == null || !relations.canRelateTo(author) || relations.isBlocked(author.id)) return openProfile()
        val known = relations.relation(author)
        if (known != null) return decide(known.following)
        if (deciding?.isActive == true) return
        deciding = scope.launch {
            // Null when it takes too long: the menu opens anyway and fills in Follow once it's known.
            val loaded = withTimeoutOrNull(DECIDE_MS) { relations.load(author) }
            if (loaded == false) openProfile() else decide(relations.relation(author)?.following == true)
        }
    }

    val followBadge: Boolean
        get() = relations != null && relations.canRelateTo(author) && relations.relation(author)?.following == false

    private fun decide(following: Boolean) {
        if (following) openProfile() else menuOpen = true
    }

    private companion object {
        const val DECIDE_MS = 600L
    }
}

/** Null where profiles can't be opened, e.g. in previews. */
@Composable
fun rememberAuthorTap(author: PostAuthor): AuthorTap? {
    val openProfile = LocalOpenProfile.current ?: return null
    val relations = LocalRelations.current
    val scope = rememberCoroutineScope()
    // On their own profile there's nothing to choose: following them is at the top.
    val here = LocalShownProfile.current.equals(author.handle, ignoreCase = true)
    return remember(author, relations, openProfile, here) {
        AuthorTap(author, relations.takeIf { !here }, scope) { openProfile(author.handle) }
    }
}

/** The menu [tap] opens, next to whatever it's placed in. */
@Composable
fun AuthorMenu(tap: AuthorTap) {
    val relations = tap.relations ?: return
    val close = { tap.menuOpen = false }
    if (tap.menuOpen) LaunchedEffect(tap) { relations.load(tap.author) }
    val relation = relations.relation(tap.author)
    val following = relation?.following == true
    PopupMenu(
        expanded = tap.menuOpen,
        onDismiss = close,
        items = listOf(
            ActionMenuItem(
                stringResource(if (following) R.string.unfollow else R.string.follow),
                if (following) LucideR.drawable.lucide_ic_user_check else LucideR.drawable.lucide_ic_user_plus,
                enabled = relation != null && !relation.sending,
            ) { relations.toggleFollow(tap.author) },
            ActionMenuItem(stringResource(R.string.open_profile), LucideR.drawable.lucide_ic_user_round) { tap.openProfile() },
        ),
        header = {
            Text(
                tap.author.displayName.ifBlank { tap.author.handle },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "@" + tap.author.handle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
    )
}

@Composable
fun FollowBadge(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier
            .size(18.dp)
            .border(2.dp, colors.background, CircleShape)
            .padding(2.dp)
            .background(colors.primary, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(LucideR.drawable.lucide_ic_plus), null, Modifier.size(10.dp), tint = colors.onPrimary)
    }
}

/** The handle of the profile being shown, if any. */
val LocalShownProfile = staticCompositionLocalOf<String?> { null }
