package cc.ysocial.android.settings

import com.composables.icons.lucide.R as LucideR
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import cc.ysocial.android.R

/** Same choices as the web's theme selector. */
enum class ThemeMode(@StringRes val label: Int) {
    System(R.string.theme_system),
    Light(R.string.theme_light),
    Dark(R.string.theme_dark),
}

enum class ThemeChoice(@StringRes val label: Int, @DrawableRes val icon: Int) {
    System(R.string.theme_system, LucideR.drawable.lucide_ic_monitor),
    Light(R.string.theme_light, LucideR.drawable.lucide_ic_sun),
    Dark(R.string.theme_dark, LucideR.drawable.lucide_ic_moon),
    Black(R.string.theme_black, LucideR.drawable.lucide_ic_moon_star),
}

val AppearanceSettings.themeChoice: ThemeChoice
    get() = when (themeMode) {
        ThemeMode.System -> ThemeChoice.System
        ThemeMode.Light -> ThemeChoice.Light
        ThemeMode.Dark -> if (oledDark) ThemeChoice.Black else ThemeChoice.Dark
    }

fun AppearanceSettings.choose(choice: ThemeChoice) {
    when (choice) {
        ThemeChoice.System -> updateThemeMode(ThemeMode.System)
        ThemeChoice.Light -> updateThemeMode(ThemeMode.Light)
        ThemeChoice.Dark -> {
            updateThemeMode(ThemeMode.Dark)
            updateOledDark(false)
        }
        ThemeChoice.Black -> {
            updateThemeMode(ThemeMode.Dark)
            updateOledDark(true)
        }
    }
}
