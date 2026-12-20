package cc.ysocial.android.profile

import com.composables.icons.lucide.R as LucideR
import cc.ysocial.shared.share.ShareLinks
import cc.ysocial.shared.contract.Profile
import cc.ysocial.android.profile.edit.ProfileSettings
import cc.ysocial.android.account.AccountApis
import cc.ysocial.android.BuildConfig
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Text
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import cc.ysocial.android.R
import cc.ysocial.android.navigation.SignedInAccount
import cc.ysocial.android.post.PostAuthor
import cc.ysocial.android.post.toAuthor
import cc.ysocial.android.post.toPost
import cc.ysocial.android.post.LocalOpenProfile
import cc.ysocial.android.post.menu.LocalPostMenu
import cc.ysocial.android.relations.LocalRelations
import cc.ysocial.shared.api.ProfilesApi
import cc.ysocial.shared.contract.ConnectionList
import cc.ysocial.shared.contract.ProfilePage
import cc.ysocial.shared.network.ApiError
import java.util.Date

/**
 * The signed-in account's profile, loaded from `GET /api/profiles/:handle`. Until it arrives the
 * header shows what the session already knows and the tabs show a spinner. The last page is kept
 * in [cache], so coming back to the tab (which the pager disposes) shows it at once while it reloads.
 */
@Composable
fun AccountProfileScreen(
    account: SignedInAccount,
    api: ProfilesApi,
    onEditProfileClick: () -> Unit = {},
    accountApis: AccountApis? = null,
    onProfileChanged: () -> Unit = {},
    /** Changes when the profile was edited, to load it again. */
    edits: Int = 0,
    cache: MutableMap<String, ProfilePage> = remember { HashMap() },
) {
    var attempt by remember { mutableIntStateOf(0) }
    var page by remember(account.handle) { mutableStateOf(cache[account.handle]) }
    var error by remember(account.handle) { mutableStateOf<ApiError?>(null) }
    val menu = LocalPostMenu.current
    LaunchedEffect(account.handle, attempt, edits) {
        error = null
        try {
            val since = System.nanoTime()
            page = api.profile(account.handle).also {
                cache[account.handle] = it
                menu?.onLoaded(it.toFeed().posts, since)
            }
        } catch (failure: ApiError) {
            error = failure
        }
    }

    // Following from the followers drawer, or deleting a post, changes only the counts: refresh those, keeping the
    // tabs and any further pages already loaded.
    var headerRefresh by remember(account.handle) { mutableIntStateOf(0) }
    LaunchedEffect(account.handle, menu) { menu?.deletions?.collect { headerRefresh++ } }
    val relations = LocalRelations.current
    LaunchedEffect(account.handle, relations) { relations?.changes?.collect { headerRefresh++ } }
    LaunchedEffect(account.handle, headerRefresh) {
        if (headerRefresh == 0) return@LaunchedEffect
        try {
            val fresh = api.profile(account.handle)
            page = (page?.withHeaderOf(fresh) ?: fresh).also { cache[account.handle] = it }
        } catch (_: ApiError) {
            // The counts stay as they were; the next visit reloads them.
        }
    }

    val paging = rememberProfilePaging(account.handle, api, page = { page }) { next ->
        page = next
        cache[account.handle] = next
    }

    var sheet by rememberSaveable(account.handle) { mutableStateOf<ConnectionList?>(null) }
    var editing by rememberSaveable(account.handle) { mutableStateOf(false) }
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val copiedLabel = stringResource(R.string.link_copied)
    val loaded = page
    val profile = loaded?.profile
    val failed = error?.takeIf { loaded == null }
    ProfileScreen(
        displayName = profile?.displayName ?: account.displayName,
        paint = profile?.paint,
        eveStar = profile?.eveStar,
        handle = profile?.handle ?: account.handle,
        avatarUrl = profile?.avatarUrl ?: account.avatarUrl,
        bannerUrl = profile?.bannerUrl,
        bannerCrop = profile?.bannerCrop,
        pronouns = profile?.pronouns ?: account.pronouns,
        bio = profile?.bio.orEmpty(),
        joined = profile?.let { Date(it.createdAtMillis) },
        feed = loaded?.toFeed() ?: ProfileFeed(),
        followerCount = profile?.followerCount,
        followingCount = profile?.followingCount,
        postCount = profile?.postCount,
        onFollowersClick = { sheet = ConnectionList.Followers },
        onFollowingClick = { sheet = ConnectionList.Following },
        onEditProfileClick = onEditProfileClick,
        details = profile,
        liveOnTwitch = rememberTwitchLive(api, profile),
        loading = loaded == null && error == null,
        errorMessage = failed?.let { "${stringResource(R.string.profile_load_failed)} (${it.traceCode})" },
        onRetry = { attempt++ },
        paging = paging,
        ownActions = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                SlimButton(
                    label = stringResource(R.string.edit_profile),
                    icon = LucideR.drawable.lucide_ic_pencil,
                    modifier = Modifier.weight(1f),
                    onClick = { if (accountApis != null) editing = true else onEditProfileClick() },
                )
                SlimButton(
                    label = stringResource(R.string.copy_link),
                    icon = LucideR.drawable.lucide_ic_link_2,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        clipboard.setText(AnnotatedString(ShareLinks.profile(BuildConfig.API_URL, profile?.handle ?: account.handle)))
                        Toast.makeText(context, copiedLabel, Toast.LENGTH_SHORT).show()
                    },
                )
            }
        },
    )
    if (editing && accountApis != null) {
        EditProfileSheet(
            apis = accountApis,
            handle = account.handle,
            cached = profile,
            onChanged = onProfileChanged,
            onDismiss = { editing = false },
        )
    }
    sheet?.let { list ->
        ConnectionsSheet(
            handle = account.handle,
            initial = list,
            api = api,
            onDismiss = { sheet = null },
            onOpenProfile = LocalOpenProfile.current,
            // Following or unfollowing from the drawer changes the following count.
            onFollowChanged = { headerRefresh++ },
        )
    }
}

internal fun ProfilePage.toFeed(): ProfileFeed {
    val owner = PostAuthor(displayName = profile.displayName, handle = profile.handle, avatarUrl = profile.avatarUrl, id = profile.id, paint = profile.paint, eveStar = profile.eveStar)
    return ProfileFeed(
        // The pinned post may be older than the first page, or also be on it.
        posts = (listOfNotNull(pinnedPost) + posts).distinctBy { it.id }.map { it.toPost() },
        replies = replies.map { ReplyThread(parent = it.parent?.toPost(), reply = it.post.toPost()) },
        reposts = reposts.map { post -> Repost(post = post.toPost(), by = repostedBy[post.id]?.by?.toAuthor() ?: owner) },
    )
}

@Composable
private fun SlimButton(label: String, @DrawableRes icon: Int, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        modifier = modifier
            .height(34.dp)
            .clip(shape)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp),
    ) {
        Icon(painterResource(icon), null, Modifier.size(15.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditProfileSheet(apis: AccountApis, handle: String, cached: Profile?, onChanged: () -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
        ) {
            Text(
                stringResource(R.string.edit_profile),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
            )
            ProfileSettings(apis, handle, cached, onChanged)
        }
    }
}
