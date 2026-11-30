package fi.skillit.math.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import fi.skillit.engine.AnswerInput
import fi.skillit.engine.AnswerSpec
import fi.skillit.engine.CheckResult
import fi.skillit.engine.adaptive.InputMethod
import fi.skillit.engine.pack.PackExercise

/**
 * "Laske allekkain": scratch column multiplication beside a step or word problem with a bigger product.
 *
 * The child writes the two numbers to multiply, so the helper never tells which calculation comes next; the app
 * then draws the column for them and checks it on request. Nothing here is scored, logged or sent to the
 * handwriting coach (its cells use their own item ids). The child copies the product to the real answer.
 *
 * Every opening, retry and "Vaihda luvut" starts a fresh round with new item ids: the pen keeps ink per item id
 * for the whole lesson, and reusing an id would show old ink over an empty, unreadable draft.
 */
@Composable
fun ColumnHelper(exerciseId: String, input: DigitInput, enabled: Boolean, open: Boolean, onOpen: (Boolean) -> Unit) {
    OutlinedButton(onClick = { onOpen(!open) }, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
        Text(if (open) "Piilota allekkain" else "Laske allekkain")
    }
    if (!open) return
    var round by remember(exerciseId) { mutableIntStateOf(nextScratchRound()) }
    val item = "$exerciseId$SCRATCH_ITEM$round"
    val factors = remember(item) { AnswerDraft(BoardKind.Scratch(FACTOR_CELLS)) }
    var column by remember(item) { mutableStateOf<Pair<Int, Int>?>(null) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val chosen = column
            if (chosen == null) {
                Text("Kirjoita luvut, jotka haluat kertoa. Isompi luku ylös.")
                Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FACTOR_CELLS.forEachIndexed { i, cell ->
                        if (i > 0) Text("·", style = MaterialTheme.typography.headlineMedium)
                        input.Cell(item, cell, factors.values[cell.id] ?: CellValue.Empty, factors.focused == cell.id,
                            CellMark.NONE, enabled, onFocus = { factors.focused = cell.id }, onValue = { factors.set(cell.id, it) }, modifier = Modifier)
                    }
                }
                val top = factors.values[FACTOR_CELLS[0].id]?.value
                val bottom = factors.values[FACTOR_CELLS[1].id]?.value
                val problem = scratchProblem(top, bottom)
                factors.pendingAsk?.let { cell ->
                    ConfirmDigit(cell, factors.values.getValue(cell.id).ask!!) { digit ->
                        factors.set(cell.id, input.confirm(item, cell, factors.values.getValue(cell.id), digit))
                    }
                }
                problem?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                if (input.method != InputMethod.PEN) {
                    val focused = FACTOR_CELLS.find { it.id == factors.focused }
                    input.Controls(focused, focused?.let { factors.values[it.id] }, enabled,
                        onValue = { v -> focused?.let { factors.set(it.id, v) } }, onNext = { factors.next() })
                }
                Button(onClick = { if (top != null && bottom != null) column = top to bottom },
                    enabled = enabled && problem == null, modifier = Modifier.heightIn(min = 48.dp)) { Text("Tee allekkain") }
            } else {
                ScratchColumn(item, chosen.first, chosen.second, input, enabled)
                TextButton(onClick = { round = nextScratchRound() }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Vaihda luvut") }
            }
        }
    }
}

@Composable
private fun ScratchColumn(item: String, top: Int, bottom: Int, input: DigitInput, enabled: Boolean) {
    val spec = remember(top, bottom) { runCatching { AnswerSpec.ColumnMultiplication.layout(top, bottom) }.getOrNull() }
    if (spec == null) { Text("Näitä lukuja ei voi laskea tässä allekkain. Vaihda luvut."); return }
    // Its own item id per pair, so the pen keeps separate ink for each scratch calculation.
    val exercise = remember(spec) { PackExercise("$item-$top-$bottom", "", "", "", spec, "$top * $bottom") }
    val draft = remember(exercise.id) { AnswerDraft(BoardKind.Column(spec)) }
    var checked by remember(exercise.id) { mutableStateOf<Pair<AnswerInput.Cells, CheckResult>?>(null) }
    // A check only stands for the digits it saw: writing again clears the marks.
    val result = checked?.takeIf { it.first == draft.input() }?.second
    // The pen needs no extra controls; the number pad does, for the scratch cells.
    MathBoard(exercise, draft, input, result, enabled, controls = input.method != InputMethod.PEN, helpers = false)
    Button(onClick = { spec.check(draft.input())?.let { checked = draft.input() to it } },
        enabled = enabled && draft.complete, modifier = Modifier.heightIn(min = 48.dp)) { Text("Tarkista lasku") }
    if (result != null) {
        Text(if (result.correct) "Oikein! $top · $bottom = ${top * bottom}. " +
            if (input.method == InputMethod.PEN) "Kirjoita tulo oikeaan ruutuun." else "Piilota allekkain ja kirjoita tulo oikeaan ruutuun." else "Katso merkittyä ruutua vielä.",
            style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
}

/** Why these numbers do not make a column yet, or null when they do. */
internal fun scratchProblem(top: Int?, bottom: Int?): String? = when {
    top == null || bottom == null -> "Kirjoita molemmat luvut."
    top < 2 || bottom < 2 -> "Kerro luvuilla, jotka ovat vähintään 2."
    top < bottom -> "Kirjoita isompi luku ylös."
    bottom >= 100 -> "Alemmassa luvussa saa olla enintään kaksi numeroa."
    top.toLong() * bottom > 99_999 -> "Tulo on liian suuri tähän ruutuun."
    else -> null
}

private val FACTOR_CELLS = listOf(InputCell("top", "Ylempi luku", 4), InputCell("bottom", "Alempi luku", 2))
private const val SCRATCH_ITEM = "~allekkain"
private val scratchRounds = java.util.concurrent.atomic.AtomicInteger()
private fun nextScratchRound() = scratchRounds.incrementAndGet()
