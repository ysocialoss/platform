package cc.ysocial.android.profile.edit

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import cc.ysocial.android.ui.components.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import cc.ysocial.android.ui.components.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cc.ysocial.android.account.AccountApis
import cc.ysocial.android.profile.ProfileBanner
import cc.ysocial.android.R
import cc.ysocial.android.ui.components.UserAvatar
import cc.ysocial.android.ui.errorMessage
import cc.ysocial.shared.api.ProfileDetails
import cc.ysocial.shared.api.PronounSuggestions
import cc.ysocial.shared.contract.Profile
import cc.ysocial.shared.network.ApiError
import com.composables.icons.lucide.R as LucideR
import kotlinx.coroutines.launch

@Composable
private fun rememberEditedProfile(apis: AccountApis, handle: String, cached: Profile?): EditedProfile {
    val edited = remember(handle) { EditedProfile(cached) }
    LaunchedEffect(handle, edited.attempt) {
        if (edited.profile != null) return@LaunchedEffect
        edited.loadError = null
        try {
            edited.profile = apis.profiles.card(handle).profile
        } catch (failure: ApiError) {
            edited.loadError = failure
        }
    }
    return edited
}

private class EditedProfile(cached: Profile?) {
    var profile by mutableStateOf(cached)
    var loadError by mutableStateOf<ApiError?>(null)
    var attempt by mutableIntStateOf(0)
}

@Composable
private fun ProfileLoading(edited: EditedProfile) {
    val failure = edited.loadError
    if (failure != null) {
        ErrorText("${stringResource(R.string.profile_load_failed)} (${failure.traceCode})")
        OutlinedButton(onClick = { edited.attempt++ }) { Text(stringResource(R.string.try_again)) }
    } else {
        Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
    }
}

@Composable
fun ProfileSettings(apis: AccountApis, handle: String, cached: Profile?, onChanged: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val edited = rememberEditedProfile(apis, handle, cached)
    val saved = edited.profile
    val details = remember(saved) { saved?.let { ProfileDetails(it.handle, it.displayName, it.bio, it.pronouns) } }
    var draft by rememberSaveable(stateSaver = DetailsSaver) { mutableStateOf<ProfileDetails?>(null) }
    LaunchedEffect(details) { if (draft == null) draft = details }
    var suggestions by remember { mutableStateOf(PronounSuggestions()) }
    LaunchedEffect(Unit) {
        try {
            suggestions = apis.account.pronounSuggestions()
        } catch (_: ApiError) {
        }
    }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var picture by rememberSaveable { mutableStateOf(false) }
    var banner by rememberSaveable { mutableStateOf(false) }

    val editing = draft ?: details
    val status = rememberHandleStatus(apis.account, editing?.handle.orEmpty(), details?.handle.orEmpty())
    val valid = editing != null && displayNameProblem(editing.displayName) == null &&
        (status == HandleStatus.Available || status == HandleStatus.Unknown)

    fun save() {
        val before = details ?: return
        val after = editing?.let { it.copy(pronouns = it.pronouns.trim()) } ?: return
        if (saving || !valid || after == before) return
        saving = true
        error = null
        scope.launch {
            try {
                apis.account.updateProfile(before, after)
                edited.profile = edited.profile?.copy(handle = after.handle, displayName = after.displayName, bio = after.bio, pronouns = after.pronouns)
                draft = null
                onChanged()
            } catch (failure: ApiError) {
                error = errorMessage(context, failure)
            } finally {
                saving = false
            }
        }
    }

    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (saved == null || editing == null) {
            ProfileLoading(edited)
        } else {
            ProfilePictures(saved, enabled = !saving, onPicture = { picture = true }, onBanner = { banner = true })
            error?.let { ErrorText(it) }
            ProfileFields(editing, { draft = it }, status, suggestions, enabled = !saving)
            Button(onClick = ::save, enabled = valid && !saving && editing != details, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(if (saving) R.string.picture_saving else R.string.edit_save))
            }
        }
    }
    if (saved != null && picture) {
        AvatarEditor(
            api = apis.account,
            onChanged = {
                edited.profile = saved.copy(avatarUrl = it)
                picture = false
                onChanged()
            },
            onDismiss = { picture = false },
        )
    }
    if (saved != null && banner) {
        BannerEditor(
            api = apis.account,
            gifs = apis.gifs,
            current = saved.bannerUrl,
            onChanged = { url, crop ->
                edited.profile = saved.copy(bannerUrl = url, bannerCrop = crop)
                banner = false
                onChanged()
            },
            onDismiss = { banner = false },
        )
    }
}

@Composable
fun PaintSettings(apis: AccountApis, handle: String, cached: Profile?, onChanged: () -> Unit) {
    val edited = rememberEditedProfile(apis, handle, cached)
    val saved = edited.profile
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (saved == null) {
            ProfileLoading(edited)
        } else {
            PaintPicker(apis.paints, saved.displayName.ifBlank { saved.handle }, saved.paint) {
                edited.profile = saved.copy(paint = it)
                onChanged()
            }
        }
    }
}

private val DetailsSaver = listSaver<ProfileDetails?, String>(
    save = { details -> details?.run { listOf(handle, displayName, bio, pronouns) }.orEmpty() },
    restore = { if (it.size == 4) ProfileDetails(it[0], it[1], it[2], it[3]) else null },
)

/** The banner and picture as on the profile, each with a camera to change it. */
@Composable
internal fun ProfilePictures(profile: Profile, enabled: Boolean, onPicture: () -> Unit, onBanner: () -> Unit) {
    Box(Modifier.padding(bottom = 36.dp)) {
        ProfileBanner(
            modifier = Modifier.fillMaxWidth().clickable(
                enabled = enabled,
                role = Role.Button,
                onClickLabel = stringResource(R.string.banner_change),
                onClick = onBanner,
            ),
            url = profile.bannerUrl,
            crop = profile.bannerCrop,
        )
        Row(
            Modifier
                .align(Alignment.BottomEnd)
                .padding(8.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.55f))
                .clickable(enabled = enabled, role = Role.Button, onClick = onBanner)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(LucideR.drawable.lucide_ic_camera), null, Modifier.size(16.dp), tint = Color.White)
            Text(
                stringResource(if (profile.bannerUrl == null) R.string.banner_add else R.string.banner_change),
                style = MaterialTheme.typography.labelMedium,
                color = Color.White,
            )
        }
        val change = stringResource(R.string.avatar_change)
        Box(
            Modifier
                .align(Alignment.BottomStart)
                .offset(x = 12.dp, y = 36.dp)
                .size(72.dp)
                .background(MaterialTheme.colorScheme.background, RoundedCornerShape(30))
                .clickable(enabled = enabled, role = Role.Button, onClick = onPicture)
                .semantics { contentDescription = change }
                .padding(4.dp),
        ) {
            UserAvatar(url = profile.avatarUrl, modifier = Modifier.fillMaxSize(), hat = false, name = profile.displayName.ifBlank { profile.handle })
            Box(
                Modifier.fillMaxSize().clip(RoundedCornerShape(30)).background(Color.Black.copy(alpha = 0.35f)),
                contentAlignment = Alignment.Center,
            ) { Icon(painterResource(LucideR.drawable.lucide_ic_camera), null, Modifier.size(20.dp), tint = Color.White) }
        }
    }
}
