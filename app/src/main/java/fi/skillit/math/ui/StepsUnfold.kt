package fi.skillit.math.ui

import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import fi.skillit.engine.pack.Expression
import kotlinx.coroutines.delay

/**
 * "Näin se lasketaan": the calculation unfolds one line at a time, as the child writes it in the book. The part
 * calculated next is highlighted, and on the next line its result stands in its place. Shown after a step item
 * is checked; [replay] restarts it. With animations off (system setting) every line shows at once.
 */
@Composable
fun StepsUnfold(expression: String, modifier: Modifier = Modifier) {
    val lines = remember(expression) { runCatching { Expression.parse(expression).unfold() }.getOrNull() } ?: return
    val context = LocalContext.current
    val animate = remember { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f }
    var run by remember(expression) { mutableIntStateOf(0) }
    var shown by remember(expression, run) { mutableIntStateOf(if (animate) 1 else lines.size) }
    LaunchedEffect(expression, run) {
        while (shown < lines.size) { delay(UNFOLD_LINE_MS); shown++ }
    }
    Card(modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Näin se lasketaan", style = MaterialTheme.typography.titleMedium)
            lines.forEachIndexed { i, line ->
                AnimatedVisibility(visible = i < shown, enter = fadeIn() + expandVertically()) {
                    UnfoldLine(line, first = i == 0, last = i == lines.lastIndex)
                }
            }
            if (animate && shown >= lines.size && lines.size > 1) {
                TextButton(onClick = { run++ }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Näytä uudelleen") }
            }
        }
    }
}

@Composable
private fun UnfoldLine(line: List<Expression.Piece>, first: Boolean, last: Boolean) {
    val spoken = spoken(line)
    // Consecutive active pieces share one highlight, so "2 · 500" reads as one calculation.
    val runs = mutableListOf<MutableList<Expression.Piece>>()
    line.forEach { p -> if (runs.lastOrNull()?.last()?.active == p.active) runs.last() += p else runs += mutableListOf(p) }
    Row(Modifier.horizontalScroll(rememberScrollState()).clearAndSetSemantics {
        contentDescription = if (last) "Vastaus $spoken" else if (first) spoken else "on $spoken"
    }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(if (first) "" else "=", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.width(20.dp))
        runs.forEach { run ->
            val box = if (run.first().active) Modifier.background(MaterialTheme.colorScheme.tertiaryContainer, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp)
                else Modifier
            Text(buildAnnotatedString {
                run.forEachIndexed { i, piece ->
                    // No space after "(" or before ")": the line reads like the book, "2 · (200 + 300)".
                    if (i > 0 && run[i - 1].text != "(" && piece.text != ")") append(' ')
                    if (piece.result) withStyle(SpanStyle(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)) { append(piece.text) }
                    else append(piece.text)
                }
            }, box, style = MaterialTheme.typography.headlineSmall,
                color = if (run.first().active) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSurface)
        }
    }
}

/** The line as TalkBack reads it in Finnish: "2 kertaa sulkeissa 200 plus 300". */
internal fun spoken(line: List<Expression.Piece>): String = line.mapNotNull {
    when (it.text) {
        "·" -> "kertaa"; ":" -> "jaettuna"; "+" -> "plus"; "-" -> "miinus"; "(" -> "sulkeissa"; ")" -> null
        else -> it.text
    }
}.joinToString(" ")

/** Long enough to read the highlighted part and see where its result goes. */
const val UNFOLD_LINE_MS = 1_400L
