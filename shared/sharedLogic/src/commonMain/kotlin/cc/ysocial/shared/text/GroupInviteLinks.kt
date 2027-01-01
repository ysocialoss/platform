package cc.ysocial.shared.text

data class InviteText(val text: String, val inviteIds: List<String>)

object GroupInviteLinks {
    val useLimits: List<Int?> = listOf(1, 5, 10, 25, null)

    val lifetimes: List<Int?> = listOf(3_600, 86_400, 604_800, 2_592_000, null)

    private val path = Regex("^/messages/invite/([0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12})/?$", RegexOption.IGNORE_CASE)
    private val spaces = Regex("[ \\t]{2,}")

    fun url(origin: String, inviteId: String): String = "${origin.trimEnd('/')}/messages/invite/$inviteId"

    fun idOf(href: String, ownHosts: Set<String>): String? {
        val rest = href.substringAfter("://")
        val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        if ('@' in authority || ownHosts.none { it.equals(authority, ignoreCase = true) }) return null
        val linkPath = rest.drop(authority.length).substringBefore('?').substringBefore('#')
        return path.find(linkPath)?.groupValues?.get(1)?.lowercase()
    }

    fun extract(content: String, ownHosts: Set<String>): InviteText {
        val found = PostText.links(content, ownHosts).mapNotNull { link -> idOf(link.href, ownHosts)?.let { link.text to it } }
        if (found.isEmpty()) return InviteText(content, emptyList())
        val lines = content.split('\n').mapNotNull { line ->
            var rest = line
            for ((written, _) in found) rest = rest.replace("<$written>", "").replace(written, "")
            if (rest == line) line else rest.replace(spaces, " ").trim().ifEmpty { null }
        }
        return InviteText(lines.joinToString("\n").trim(), found.map { it.second }.distinct())
    }
}
