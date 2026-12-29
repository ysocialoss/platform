package cc.ysocial.android.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import cc.ysocial.android.ui.theme.Corners

internal sealed interface ChangelogLine {
    val text: String

    data class Heading(override val text: String) : ChangelogLine

    data class Bullet(override val text: String) : ChangelogLine

    data class Paragraph(override val text: String) : ChangelogLine
}

internal fun changelogLines(markdown: String): List<ChangelogLine> = markdown.lines().map(String::trim).mapNotNull { line ->
    when {
        line.isEmpty() || line.startsWith("# ") -> null
        line.startsWith("#") -> ChangelogLine.Heading(line.trimStart('#').trim())
        line.startsWith("- ") || line.startsWith("* ") -> ChangelogLine.Bullet(line.drop(2).trim())
        else -> ChangelogLine.Paragraph(line)
    }
}

@Composable
internal fun UpdateChangelog(markdown: String) {
    val lines = remember(markdown) { changelogLines(markdown) }
    if (lines.isEmpty()) return
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = Corners.lg, modifier = Modifier.fillMaxWidth()) {
        Column(
            Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            lines.forEach { line ->
                when (line) {
                    is ChangelogLine.Heading -> Text(
                        line.text,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(top = 4.dp).semantics { heading() },
                    )
                    is ChangelogLine.Bullet -> Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("•", style = MaterialTheme.typography.bodySmall)
                        Text(line.text, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Start)
                    }
                    is ChangelogLine.Paragraph -> Text(line.text, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Start)
                }
            }
        }
    }
}
