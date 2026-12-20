package cc.ysocial.android.settings

import cc.ysocial.android.profile.edit.PaintSettings
import cc.ysocial.android.profile.edit.ProfileSettings
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import cc.ysocial.android.account.AccountApis
import cc.ysocial.android.dm.DmController
import cc.ysocial.android.navigation.SignedInAccount
import cc.ysocial.android.push.PushController
import cc.ysocial.android.R
import cc.ysocial.shared.contract.Profile
import cc.ysocial.android.auth.SessionController

/**
 * A section of the settings that's about the signed-in account. Waiting for approval, an account
 * can only change its profile, delete itself and get its data, as on the web.
 */
@Composable
fun AccountSection(
    section: SettingsSection,
    session: SessionController,
    account: SignedInAccount?,
    approved: Boolean,
    apis: AccountApis,
    cached: Profile?,
    /** Changes when the profile was edited, to load it again. */
    edits: Int,
    dm: DmController,
    push: PushController,
    onSignIn: () -> Unit,
    onProfileChanged: () -> Unit,
    onBlockedAccounts: () -> Unit,
    onModeration: () -> Unit,
    onNavigation: () -> Unit,
    onDeleted: () -> Unit,
) {
    val waiting = !approved && (section == SettingsSection.Connections || section == SettingsSection.Notifications)
    when {
        section == SettingsSection.Appearance -> AccountAppearance(session, onNavigation)
        account == null -> SettingsClosed(stringResource(R.string.settings_sign_in), onSignIn)
        waiting -> SettingsClosed(stringResource(R.string.settings_waitlist))
        section == SettingsSection.Account -> {
            if (approved) StatusSetting()
            AccountSettings(apis, account, approved, onDeleted)
        }
        section == SettingsSection.Profile -> ProfileSettings(apis, account.handle, cached, onProfileChanged)
        section == SettingsSection.Paint -> PaintSettings(apis, account.handle, cached, onProfileChanged)
        section == SettingsSection.Connections -> ConnectionsSettings(apis, Modifier.padding(horizontal = 16.dp), onProfileChanged)
        section == SettingsSection.Notifications -> NotificationSettings(apis.notifications, push)
        section == SettingsSection.Privacy -> PrivacySettings(apis, dm, approved, onBlockedAccounts, onModeration)
    }
}
