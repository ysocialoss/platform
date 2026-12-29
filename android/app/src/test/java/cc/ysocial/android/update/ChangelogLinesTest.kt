package cc.ysocial.android.update

import org.junit.Assert.assertEquals
import org.junit.Test

class ChangelogLinesTest {
    @Test
    fun `reads headings, bullets and paragraphs without the title`() = assertEquals(
        listOf(
            ChangelogLine.Paragraph("Intro."),
            ChangelogLine.Heading("New"),
            ChangelogLine.Bullet("First"),
            ChangelogLine.Bullet("Second"),
        ),
        changelogLines("# ysocial 0.3.0\n\nIntro.\n\n## New\n\n- First\n* Second\n"),
    )

    @Test
    fun `is empty without content`() = assertEquals(emptyList<ChangelogLine>(), changelogLines("# ysocial 0.3.0\n\n"))
}
