package cc.ysocial.android.settings

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import cc.ysocial.android.R
import com.composables.icons.lucide.R as LucideR

enum class SettingsGroup(@StringRes val title: Int) {
    Account(R.string.settings_account),
    Preferences(R.string.settings_preferences),
}

enum class SettingsSection(
    @StringRes val title: Int,
    @DrawableRes val icon: Int,
    val group: SettingsGroup,
) {
    Profile(R.string.edit_profile, LucideR.drawable.lucide_ic_user_pen, SettingsGroup.Account),
    Paint(R.string.settings_paint, LucideR.drawable.lucide_ic_paintbrush, SettingsGroup.Account),
    Connections(R.string.settings_connections, LucideR.drawable.lucide_ic_link_2, SettingsGroup.Account),
    Account(R.string.settings_manage_account, LucideR.drawable.lucide_ic_user_cog, SettingsGroup.Account),
    Appearance(R.string.settings_appearance, LucideR.drawable.lucide_ic_palette, SettingsGroup.Preferences),
    Notifications(R.string.settings_notifications, LucideR.drawable.lucide_ic_bell, SettingsGroup.Preferences),
    Privacy(R.string.settings_privacy, LucideR.drawable.lucide_ic_shield_check, SettingsGroup.Preferences),
}
