package cc.ysocial.android.home

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import cc.ysocial.android.R
import cc.ysocial.android.changelog.WhatsNew
import com.composables.icons.lucide.R as LucideR

/** The web's header menu: the same entries in the same order. Pages the app doesn't have open in the browser. */
enum class HomeMenuItem(@StringRes val label: Int, @DrawableRes val icon: Int, private val path: String?) {
    WhatsNew(R.string.menu_whats_new, LucideR.drawable.lucide_ic_megaphone, null),
    Events(R.string.menu_events, LucideR.drawable.lucide_ic_trophy, "/events"),
    Report(R.string.menu_report, LucideR.drawable.lucide_ic_flag, "/report"),
    Bug(R.string.menu_bug, LucideR.drawable.lucide_ic_bug, "/bug"),
    Privacy(R.string.menu_privacy, LucideR.drawable.lucide_ic_file_text, "/legal/privacy"),
    Terms(R.string.menu_terms, LucideR.drawable.lucide_ic_file_text, "/legal/terms"),
    Imprint(R.string.menu_imprint, LucideR.drawable.lucide_ic_file_text, "/legal/imprint"),
    Contact(R.string.menu_contact, LucideR.drawable.lucide_ic_mail, "/contact"),
    OpenSource(R.string.menu_open_source, LucideR.drawable.lucide_ic_code_xml, "https://git.ysocial.cc/"),
    ;

    /** The page to open, or null for what the app shows itself. */
    fun url(baseUrl: String): String? = path?.let { if (it.startsWith("/")) baseUrl.trimEnd('/') + it else it }
}
