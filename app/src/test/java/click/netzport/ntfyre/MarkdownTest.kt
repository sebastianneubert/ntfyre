package click.netzport.ntfyre

import androidx.compose.ui.text.font.FontWeight
import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownTest {
    @Test fun marksLeaveOnlyTheirText() {
        assertEquals("fat and slanted and gone and code", stripMarkdown("**fat** and *slanted* and ~~gone~~ and `code`"))
    }

    @Test fun boldIsBold() {
        val text = markdown("a **b** c")
        assertEquals("a b c", text.text)
        val span = text.spanStyles.single()
        assertEquals(FontWeight.Bold, span.item.fontWeight)
        assertEquals(2 to 3, span.start to span.end)
    }

    @Test fun listsHeadingsAndQuotesGetTheirOwnLooks() {
        assertEquals("Disk\n• one\n• two\n  • nested\n1. first\n▎ said", stripMarkdown("# Disk\n- one\n* two\n  - nested\n1. first\n> said"))
    }

    @Test fun aCodeBlockKeepsItsMarksAndLosesItsFences() {
        assertEquals("before\n**not bold**\nafter", stripMarkdown("before\n```\n**not bold**\n```\nafter"))
    }

    @Test fun aLinkShowsItsLabelAndOnlyWebLinksCount() {
        assertEquals("see docs (example.org)", stripMarkdown("see [docs](https://example.org/a)"))
        assertEquals("example.org", stripMarkdown("[example.org](https://example.org/a)"))
        assertEquals("www.example.org/x", stripMarkdown("[www.example.org/x](https://example.org/a)"))
    }

    /** A label that merely contains the real host must not hide it. */
    @Test fun aLabelThatOnlyContainsTheHostStillShowsIt() {
        assertEquals("not-evil.com (evil.com)", stripMarkdown("[not-evil.com](https://evil.com)"))
        assertEquals("evil.com.example.org (evil.com)", stripMarkdown("[evil.com.example.org](https://evil.com)"))
        assertEquals("good.com (good.com@evil.com)", stripMarkdown("[good.com](https://good.com@evil.com/x)"))
        assertEquals("[x](javascript:alert(1))", stripMarkdown("[x](javascript:alert(1))"))
    }

    @Test fun parenthesesInAnAddressStayInIt() {
        assertEquals("Foo (en.wikipedia.org)", stripMarkdown("[Foo](https://en.wikipedia.org/wiki/Foo_(bar))"))
    }

    @Test fun nestedAndTrailingMarks() {
        assertEquals("a b c", stripMarkdown("*a **b** c*"))
        assertEquals("Build C#", stripMarkdown("# Build C#"))
        assertEquals("Build", stripMarkdown("# Build #"))
    }

    @Test fun plainTextAndUnmatchedMarksStayAsTheyAre() {
        assertEquals("2 * 3 = 6 and snake_case_name", stripMarkdown("2 * 3 = 6 and snake_case_name"))
        assertEquals("a ** b", stripMarkdown("a ** b"))
        assertEquals("*not italic*", stripMarkdown("\\*not italic\\*"))
    }

    @Test fun theNotificationShowsNoMarkdown() {
        val alert = Alert("k", "t", "Disk", "**92 %** full", 3, 0, 1, Status.OPEN, 0, "x", markdown = true)
        // Its own title is enough.
        assertEquals("", Notifier.notificationText(alert))
        // Without one, the title is the name of the topic, and the text goes in without marks.
        assertEquals("92 % full", Notifier.notificationText(alert.copy(titled = false)))
        // Plain messages are untouched.
        assertEquals("**92 %** full", Notifier.notificationText(alert.copy(markdown = false)))
    }
}
