package fi.skillit.mathgen.pack

import fi.skillit.engine.AnswerSpec
import fi.skillit.engine.DigitKind
import fi.skillit.engine.TableEntry

/**
 * Self-contained HTML preview of a built pack for the parent: every item with prompt, hint, answer and
 * difficulty details, grouped by lesson, plus the private weak-spot analysis. The output contains child data
 * and must be written outside the repository (default ~/skillit-private/, owner-only).
 */
object PackPreview {
    fun render(built: BuiltPack, analysisMarkdown: String?): String = buildString {
        val pack = built.pack
        append("""<!doctype html><html lang="fi"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>${esc(pack.title)} – esikatselu</title><style>$CSS</style></head><body><main>
<h1>${esc(pack.title)} <small>${esc(pack.id)} v${pack.version}</small></h1>
<p class="lead">${built.items.size} tehtävää, ${pack.units.size} oppituntia. Jokainen vastaus on laskettu koneellisesti
(<code>mathgen</code> tai lausekkeen laskenta) ja tarkistettu ennen tätä esikatselua. Tekstit ja vihjeet ovat kielentarkastusta varten.</p>
<nav>""")
        pack.units.forEach { u -> append("<a href=\"#${u.id}\">${esc(u.title)} (${u.exercises.size})</a>") }
        append("</nav>")
        if (analysisMarkdown != null) {
            append("<section class=\"analysis\"><h2>Heikot kohdat (yksityinen, ei pakkauksessa)</h2>")
            append(markdown(analysisMarkdown)).append("</section>")
        }
        pack.units.forEach { unit ->
            val items = built.items.filter { it.unitId == unit.id }
            val mix = items.groupingBy { it.source }.eachCount().entries.joinToString(", ") { "${it.key} ${it.value}" }
            append("<section id=\"${unit.id}\"><h2>${esc(unit.title)}</h2>")
            append("<p class=\"meta\">Oppitunti ${unit.sourceRef?.lesson}, sivut ${unit.sourceRef?.pages?.joinToString(", ")} · ")
            append("${items.size} tehtävää · $mix</p>")
            items.forEachIndexed { i, item -> append(card(i + 1, item)) }
            append("</section>")
        }
        append("</main></body></html>\n")
    }

    private fun card(n: Int, item: BuiltItem): String = buildString {
        val ex = item.exercise
        val g = item.generated
        append("<article><header><span class=\"n\">$n</span><span class=\"src\">${esc(item.source)}</span>")
        append("<code>${esc(ex.id)}</code></header>")
        append("<p class=\"prompt\">${esc(ex.prompt)}</p>")
        append("<div class=\"answer\">${answer(ex.answer)}</div>")
        val details = buildList {
            if (ex.answer is AnswerSpec.ColumnMultiplication && g != null) {
                add("muistinumeroita ${g.carries}" + if (g.overflow) ", ylivuoto uuteen sarakkeeseen" else "")
            }
            if (item.source == "multi-factor" && g != null) add("helppo järjestys: ${g.smartOrder.joinToString(" · ")}")
            g?.rewardWord?.let { add("palkintosana: $it") }
        }
        if (details.isNotEmpty()) append("<p class=\"details\">${esc(details.joinToString(" · "))}</p>")
        append("<p class=\"hint\"><b>Vihje:</b> ${esc(ex.hint)}</p>")
        append("<p class=\"expl\"><b>Selitys:</b> ${esc(ex.explanation)}</p></article>")
    }

    private fun answer(a: AnswerSpec): String = when (a) {
        is AnswerSpec.Numeric -> "Vastaus: <b>${a.expected}</b>"
        is AnswerSpec.Steps -> "Vaiheet: " + a.values.joinToString(" → ") { "<b>$it</b>" }
        is AnswerSpec.MissingFactor ->
            a.factors.joinToString(" · ") { it?.toString() ?: "<b class=\"blank\">${a.expected}</b>" } + " = ${a.product}"
        is AnswerSpec.ColumnMultiplication -> column(a)
        is AnswerSpec.FillTable -> "<table class=\"grid\">" + a.rows.joinToString("") { row ->
            "<tr>" + row.joinToString("") { cell -> when (cell) {
                is TableEntry.Given -> "<td>${esc(cell.text)}</td>"
                is TableEntry.Blank -> "<td class=\"blank\">${cell.expected}</td>"
            } } + "</tr>"
        } + "</table>"
        is AnswerSpec.Choice -> a.choices.joinToString(" / ") { c ->
            if (c.id == a.correctId) "<b>${esc(c.label)}</b>" else esc(c.label)
        }
    }

    /** Written column layout: multiplicand, multiplier, carry row and result, as the child writes it. */
    private fun column(a: AnswerSpec.ColumnMultiplication): String {
        val result = a.cells.filter { it.kind == DigitKind.RESULT }
        val width = maxOf(result.maxOf { it.column } + 1, a.factors[0].toString().length + 1, a.factors[1].toString().length + 1)
        fun row(cells: Map<Int, String>, cls: String = "") = "<tr class=\"$cls\">" +
            (width - 1 downTo 0).joinToString("") { "<td>${cells[it] ?: ""}</td>" } + "</tr>"
        fun digits(n: Int) = n.toString().reversed().mapIndexed { i, c -> i to c.toString() }.toMap()
        val carries = a.cells.filter { it.kind == DigitKind.CARRY && it.expected != 0 }.associate { it.column to "${it.expected}" }
        return "<table class=\"col\">" + row(carries, "carry") + row(digits(a.factors[0])) +
            row(digits(a.factors[1]) + (width - 1 to "·"), "mul") +
            row(result.associate { it.column to "${it.expected}" }, "res") + "</table>"
    }

    /** Minimal Markdown for the analysis file: headings, lists, tables, bold and code. Everything is escaped first. */
    internal fun markdown(md: String): String = buildString {
        var list = false
        var table = false
        fun close() {
            if (list) append("</ul>").also { list = false }
            if (table) append("</table>").also { table = false }
        }
        md.lines().forEach { raw ->
            val line = raw.trim()
            when {
                line.startsWith("|") -> {
                    if (Regex("^\\|[\\s|:-]+\\|$").matches(line)) return@forEach
                    if (!table) { close(); append("<table class=\"md\">"); table = true }
                    append("<tr>" + line.trim('|').split("|").joinToString("") { "<td>${inline(it.trim())}</td>" } + "</tr>")
                }
                line.startsWith("#") -> { close(); val h = minOf(4, line.takeWhile { it == '#' }.length + 1)
                    append("<h$h>${inline(line.trimStart('#').trim())}</h$h>") }
                Regex("^([-*]|[0-9]+\\.) .*").matches(line) -> {
                    if (!list) { close(); append("<ul>"); list = true }
                    append("<li>${inline(line.substringAfter(' '))}</li>")
                }
                line.isEmpty() -> close()
                list -> { val i = lastIndexOf("</li>"); replace(i, i + 5, " ${inline(line)}</li>") }
                else -> { close(); append("<p>${inline(line)}</p>") }
            }
        }
        close()
    }

    private fun inline(text: String) = esc(text)
        .replace(Regex("\\*\\*(.+?)\\*\\*"), "<b>$1</b>")
        .replace(Regex("`(.+?)`"), "<code>$1</code>")

    internal fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private const val CSS = """
:root{--bg:#fbfaf7;--fg:#1d1d1b;--muted:#6b6862;--card:#fff;--line:#e4e0d8;--accent:#c8402e;--ok:#1f7a4d;--blank:#fff3c4}
@media (prefers-color-scheme:dark){:root{--bg:#171614;--fg:#ecebe7;--muted:#a19d95;--card:#211f1c;--line:#38352f;--accent:#f0745f;--ok:#6cc79a;--blank:#4a3f12}}
*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--fg);font:16px/1.5 system-ui,sans-serif}
main{max-width:980px;margin:0 auto;padding:16px}h1 small{font-size:.5em;color:var(--muted);font-weight:400}
h2{border-bottom:2px solid var(--accent);padding-bottom:4px;margin-top:40px}nav{display:flex;flex-wrap:wrap;gap:8px;margin:12px 0}
nav a{padding:4px 10px;border:1px solid var(--line);border-radius:16px;color:var(--fg);text-decoration:none;background:var(--card)}
.lead,.meta{color:var(--muted)}.analysis{background:var(--card);border:1px solid var(--line);border-left:4px solid var(--accent);padding:4px 16px;border-radius:8px}
article{background:var(--card);border:1px solid var(--line);border-radius:8px;padding:12px 16px;margin:12px 0}
article header{display:flex;gap:10px;align-items:baseline;font-size:.85em;color:var(--muted)}.n{font-weight:700;color:var(--accent)}
.src{background:var(--line);border-radius:4px;padding:0 6px;color:var(--fg)}code{font-size:.85em;overflow-wrap:anywhere}
.prompt{font-size:1.1em;margin:8px 0}.answer{color:var(--ok);overflow-x:auto}.hint,.expl,.details{margin:4px 0;font-size:.92em}.details{color:var(--muted)}
table{border-collapse:collapse;margin:4px 0}.grid td,.col td{border:1px solid var(--line);padding:2px 8px;text-align:center;min-width:1.8em}
.col td{border:none;font-family:ui-monospace,monospace;font-size:1.1em;padding:0 4px}.col .carry td{font-size:.75em;color:var(--accent)}
.col .mul td{border-bottom:2px solid var(--fg)}.blank,td.blank{background:var(--blank);font-weight:700}
.md td{border:1px solid var(--line);padding:4px 8px;vertical-align:top;font-size:.9em}"""
}
