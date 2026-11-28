package fi.skillit.mathgen

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Android compiles regexes with ICU, which is stricter than java.util.regex about braces: a `{` or `}` that is
 * not part of a `{m}`, `{m,}` or `{m,n}` quantifier must be escaped. The JVM accepts `\{(x)}`, ICU throws
 * PatternSyntaxException. That once stopped the math area from opening on the tablet while every JVM test
 * passed (see BundledPackOnDeviceTest). This test catches the same mistake before push by checking every
 * `Regex("…")` / `Regex("""…""")` literal in the engine, mathgen and app main sources.
 */
class IcuRegexSyntaxTest {
    private val roots = listOf("../engine/src/main", "src/main", "../app/src/main").map(::File)
    private val plain = Regex("""Regex\("((?:[^"\\]|\\.)*)"""" + "\\)")
    private val raw = Regex("Regex\\(\"\"\"(.*?)\"\"\"\\)")
    private val quantifier = Regex("""\{\d+(,\d*)?}""") // checked on the JVM only, never shipped

    /** Problems ICU would have with this pattern's braces, or an empty list. */
    fun braceProblems(pattern: String): List<String> {
        val out = mutableListOf<String>()
        var i = 0
        var inClass = false
        while (i < pattern.length) {
            val c = pattern[i]
            when {
                c == '\\' -> i++ // skip the escaped char (\{, \}, \p{L}'s name is handled below)
                inClass -> if (c == ']') inClass = false
                c == '[' -> inClass = true
                c == '{' -> {
                    val m = quantifier.matchAt(pattern, i)
                    if (m == null) out += "unescaped '{' at $i" else i = m.range.last
                }
                c == '}' -> out += "unescaped '}' at $i"
            }
            // \p{..} / \P{..}: skip the property name so its braces don't count.
            if (c == '\\' && i < pattern.length && (pattern[i] == 'p' || pattern[i] == 'P') && pattern.getOrNull(i + 1) == '{') {
                i = pattern.indexOf('}', i).takeIf { it >= 0 } ?: pattern.length
            }
            i++
        }
        return out
    }

    @Test fun checkerFlagsTheBugThatShipped() {
        assertEquals(1, braceProblems("""\{([a-z][a-z0-9]{0,15})}""").size)
        assertTrue(braceProblems("""\{([a-z][a-z0-9]{0,15})\}""").isEmpty())
        assertTrue(braceProblems("""[a-z]{2,}x{3}[{}]\p{L}\P{N}""").isEmpty())
        assertEquals(1, braceProblems("a{b").size)
    }

    @Test fun everyRegexLiteralInMainSourcesIsIcuSafe() {
        val files = roots.flatMap { r -> r.walkTopDown().filter { it.extension == "kt" }.toList() }
        assertTrue("found main sources", files.size > 10)
        var checked = 0
        val bad = files.flatMap { f ->
            val text = f.readText()
            val literals = plain.findAll(text).map { it.groupValues[1].replace("\\\\", "\\") } +
                raw.findAll(text).map { it.groupValues[1] }
            literals.flatMap { p -> checked++; braceProblems(p).map { "${f.path}: \"$p\": $it" } }.toList()
        }
        assertTrue("found regex literals", checked >= 5)
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }
}
