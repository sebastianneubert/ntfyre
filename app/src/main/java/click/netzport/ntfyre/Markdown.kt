package click.netzport.ntfyre

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.sp

/**
 * The part of Markdown that alerts use: headings, bold, italic, strike-through, code, code blocks,
 * lists, quotes, rules and links. Anything else stays as it was written.
 */
fun markdown(text: String, link: Color = Color(0xFF8AB4FF)): AnnotatedString = buildAnnotatedString {
    var fenced = false
    var started = false
    text.lines().forEach { raw ->
        val line = raw.trimEnd()
        val trimmed = line.trimStart()
        // The fence itself leaves no line behind.
        if (trimmed.startsWith("```")) {
            fenced = !fenced
            return@forEach
        }
        if (started) append("\n")
        started = true
        when {
            fenced -> withStyle(CODE) { append(line) }
            heading.matches(trimmed) -> {
                val (marks, body) = heading.matchEntire(trimmed)!!.destructured
                val size = if (marks.length <= 2) 18.sp else 16.sp
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = size)) { inline(body, link) }
            }
            rule.matches(trimmed) -> append("────────")
            quote.containsMatchIn(trimmed) -> {
                append("▎ ")
                withStyle(SpanStyle(fontStyle = FontStyle.Italic, color = Color.White.copy(alpha = 0.7f))) {
                    inline(quote.replaceFirst(trimmed, ""), link)
                }
            }
            bullet.containsMatchIn(line) -> {
                val indent = line.length - trimmed.length
                append(" ".repeat(indent) + "• ")
                inline(bullet.replaceFirst(line, ""), link)
            }
            else -> inline(line, link)
        }
    }
}

/** The same text without any markup, for places that cannot show it. */
fun stripMarkdown(text: String): String = markdown(text).text.replace(Regex("\n{3,}"), "\n\n").trim()

// Trailing hashes only close the heading when a space comes before them: "# Build C#" keeps its #.
private val heading = Regex("^(#{1,6})\\s+(.*?)(?:\\s+#+)?\\s*$")
private val rule = Regex("^(-{3,}|\\*{3,}|_{3,})$")
private val quote = Regex("^>\\s?")
private val bullet = Regex("^\\s*[-*+]\\s+")
private val CODE = SpanStyle(fontFamily = FontFamily.Monospace, background = Color.White.copy(alpha = 0.12f))

/** Marks inside a line: `code`, **bold**, *italic*, ~~strike~~, [text](url), and \* for a plain one. */
private fun AnnotatedString.Builder.inline(s: String, link: Color) {
    var i = 0
    fun word(at: Int) = at in s.indices && s[at].isLetterOrDigit()
    while (i < s.length) {
        val c = s[i]
        // Closing mark after a non-empty body, or -1.
        fun close(mark: String): Int {
            val end = s.indexOf(mark, i + mark.length)
            return if (end > i + mark.length) end else -1
        }
        when {
            c == '\\' && i + 1 < s.length && s[i + 1] in "\\`*_{}[]()#+-.!~>" -> { append(s[i + 1]); i += 2 }
            c == '`' && close("`") > 0 -> {
                val end = close("`")
                withStyle(CODE) { append(s.substring(i + 1, end)) }
                i = end + 1
            }
            (s.startsWith("**", i) || s.startsWith("__", i)) && close(s.substring(i, i + 2)) > 0 && !(c == '_' && word(i - 1)) -> {
                val end = close(s.substring(i, i + 2))
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { inline(s.substring(i + 2, end), link) }
                i = end + 2
            }
            s.startsWith("~~", i) && close("~~") > 0 -> {
                val end = close("~~")
                withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { inline(s.substring(i + 2, end), link) }
                i = end + 2
            }
            (c == '*' || c == '_') && !s.startsWith("$c$c", i) && single(s, i) > 0 && !(c == '_' && word(i - 1)) &&
                !s[i + 1].isWhitespace() && !(c == '_' && word(single(s, i) + 1)) -> {
                val end = single(s, i)
                withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { inline(s.substring(i + 1, end), link) }
                i = end + 1
            }
            c == '[' && linkAt(s, i) != null -> {
                val (label, url, next) = linkAt(s, i)!!
                withLink(LinkAnnotation.Url(url, TextLinkStyles(SpanStyle(color = link, textDecoration = TextDecoration.Underline)))) {
                    inline(label, link)
                }
                // A label can say anything, and anyone can write to a public topic: show where the link goes.
                val host = url.substringAfter(":").removePrefix("//").substringBefore('/')
                // Only a label that is the host itself (maybe with a path) needs no note; "not-evil.com" does.
                if (plainHost(label) != plainHost(host)) withStyle(SpanStyle(color = Color.White.copy(alpha = 0.6f))) { append(" ($host)") }
                i = next
            }
            else -> { append(c); i++ }
        }
    }
}

/** "https://www.Example.org/a" -> "example.org": what a label must equal to say where it goes. */
private fun plainHost(text: String) = text.trim().lowercase().substringAfter("://").substringBefore('/').removePrefix("www.")

/** The mark that closes a single * or _ at [start]: not part of a doubled mark, and not after a blank. -1 if none. */
private fun single(s: String, start: Int): Int {
    val c = s[start]
    var j = start + 1
    while (j < s.length) {
        if (s[j] != c) { j++; continue }
        if (j + 1 < s.length && s[j + 1] == c) { j += 2; continue }
        if (s[j - 1].isWhitespace() || s[j - 1] == c) { j++; continue }
        return if (j > start + 1) j else -1
    }
    return -1
}

private data class Link(val label: String, val url: String, val next: Int)

/** "[label](url)" starting at [start], or null. Only web and mail links, never a script. */
private fun linkAt(s: String, start: Int): Link? {
    val mid = s.indexOf("](", start)
    if (mid < 0) return null
    // The closing bracket that balances the opening one, so that "Foo_(bar)" stays in the address.
    var depth = 1
    var end = -1
    for (j in mid + 2 until s.length) {
        if (s[j] == '(') depth++
        else if (s[j] == ')' && --depth == 0) { end = j; break }
    }
    if (end < 0) return null
    val url = s.substring(mid + 2, end).trim()
    if (!Regex("^(https?://|mailto:)\\S+$").matches(url)) return null
    return Link(s.substring(start + 1, mid), url, end + 1)
}
