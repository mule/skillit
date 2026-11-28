package fi.skillit.ink

import kotlin.math.exp

/** One raw recogniser candidate, best first. ML Kit scores are costs: lower is better; null when the model has none. */
data class RawCandidate(val text: String, val score: Float? = null)

/** A digit with its share (0..1) of the recogniser's belief. */
data class DigitScore(val digit: Int, val confidence: Float)

/** What one box says after recognition. The game never marks an answer wrong from an [Ask] or [Unreadable]. */
sealed interface DigitReading {
    val ranked: List<DigitScore>
    /** Whether ML Kit gave scores; picks the acceptance rule that applied ([DigitRules.acceptThreshold]). */
    val scored: Boolean
    /** Sure enough to check the answer. */
    data class Accepted(val digit: Int, val confidence: Float, override val ranked: List<DigitScore>, override val scored: Boolean) : DigitReading
    /** Two digits are close: ask the child, e.g. “Tarkoititko 4 vai 9?”. [first] < [second]. */
    data class Ask(val first: Int, val second: Int, override val ranked: List<DigitScore>, override val scored: Boolean) : DigitReading {
        val question get() = "Tarkoititko $first vai $second?"
    }
    /** No usable digit: ask the child to write it again. */
    data class Unreadable(override val ranked: List<DigitScore>, override val scored: Boolean) : DigitReading {
        val message get() = "En saanut numerosta selvää. Kirjoita se uudelleen."
    }
    val top: Int? get() = ranked.firstOrNull()?.digit
}

object DigitRules {
    /** Pairs children (and recognisers) mix up. They need a wider margin before we trust the top digit. */
    val confusablePairs = setOf(setOf(4, 9), setOf(1, 7))

    /** Top-digit share needed to accept when ML Kit gave scores (weights exp(-cost)). */
    const val ACCEPT = 0.6f
    /**
     * Top-digit share needed to accept when ML Kit gave no scores, as the en-US model does on the Tab S9.
     * Rank weights 1, ½, ¼… cap a correct top digit at about 0.5 once a few candidates follow, so
     * [ACCEPT] would turn every box with any second digit into an Ask. Calibrated on 101 labelled
     * samples (#26): ML Kit's top digit was right for 98. Together with [MARGIN_UNSCORED], 0.45 accepts
     * a clear top digit, while any other digit at rank 1 still asks.
     */
    const val ACCEPT_UNSCORED = 0.45f
    /** Top-minus-second share needed to accept when ML Kit gave scores. */
    const val MARGIN = 0.25f
    /**
     * Top-minus-second share needed to accept when ML Kit gave no scores. With rank weights, a digit at
     * rank 1 trails the top one by 1/3 with two candidates (0.667 vs 0.333), and by 0.25 + a sliver that
     * shrinks with the candidate count beyond that, so [MARGIN] would accept on float rounding. 0.35 sits
     * above 1/3, the largest rank-0/rank-1 gap rank weights can give, so any digit at rank 1 must ask at
     * every candidate count. Only a digit at rank 2 or lower (gap ≥ 0.375) or a look-alike letter at rank 1
     * (half weight, gap ≥ 0.375) leaves a clear enough lead. The child is never marked wrong on ambiguity:
     * an Ask costs one tap, a wrong accept marks a right answer wrong.
     * On the 101 samples: 92 accepted correctly, 6 asked, 1 wrong (single-candidate path), 2 unreadable.
     */
    const val MARGIN_UNSCORED = 0.35f
    const val CONFUSABLE_MARGIN = 0.4f
    const val SINGLE_ACCEPT = 0.35f
    const val ASK_FLOOR = 0.1f
    private const val LOOKALIKE_WEIGHT = 0.5f

    /** Letters the recogniser returns for handwritten digits. Used at half weight. */
    private val lookalikes = mapOf(
        'l' to 1, 'I' to 1, 'i' to 1, '|' to 1, '!' to 1,
        'O' to 0, 'o' to 0, 'D' to 0,
        'Z' to 2, 'z' to 2,
        'S' to 5, 's' to 5,
        'b' to 6, 'G' to 6,
        'u' to 4, 'H' to 4,
        'B' to 8,
        'g' to 9, 'q' to 9,
    )

    /** Restricts a candidate to one digit 0–9. Returns the digit and whether it came from a look-alike letter. */
    fun digitOf(text: String): Pair<Int, Boolean>? {
        val t = text.filterNot { it.isWhitespace() }
        if (t.length != 1) return null
        val c = t[0]
        if (c in '0'..'9') return (c - '0') to false
        return lookalikes[c]?.let { it to true }
    }

    /**
     * Turns raw candidates into per-digit confidence. With scores, weights are exp(-cost); without,
     * rank weights 1, ½, ¼… Non-digit candidates keep their weight in the denominator, so a box that
     * looks more like a letter than a digit gets low confidence.
     */
    fun rank(candidates: List<RawCandidate>): List<DigitScore> {
        if (candidates.isEmpty()) return emptyList()
        val scored = isScored(candidates)
        val best = if (scored) candidates.minOf { it.score!! } else 0f
        val weights = candidates.mapIndexed { i, c ->
            if (scored) exp((best - c.score!!).toDouble()).toFloat() else 1f / (1 shl i.coerceAtMost(20))
        }
        val total = weights.sum()
        val byDigit = LinkedHashMap<Int, Float>()
        candidates.forEachIndexed { i, c ->
            val (digit, lookalike) = digitOf(c.text) ?: return@forEachIndexed
            val w = weights[i] * if (lookalike) LOOKALIKE_WEIGHT else 1f
            byDigit[digit] = (byDigit[digit] ?: 0f) + w
        }
        return byDigit.map { (d, w) -> DigitScore(d, w / total) }.sortedByDescending { it.confidence }
    }

    /** True when every candidate has an ML Kit score; otherwise [rank] falls back to rank weights. */
    fun isScored(candidates: List<RawCandidate>) = candidates.all { it.score != null }

    /** The top-digit share [read] needs before it accepts: [ACCEPT] with scores, [ACCEPT_UNSCORED] without. */
    fun acceptThreshold(scored: Boolean) = if (scored) ACCEPT else ACCEPT_UNSCORED

    fun acceptThreshold(candidates: List<RawCandidate>) = acceptThreshold(isScored(candidates))

    fun read(candidates: List<RawCandidate>): DigitReading {
        val ranked = rank(candidates)
        val scored = isScored(candidates)
        val first = ranked.getOrNull(0) ?: return DigitReading.Unreadable(ranked, scored)
        val second = ranked.getOrNull(1)
        if (second == null || second.confidence < ASK_FLOOR) {
            return if (first.confidence >= SINGLE_ACCEPT) DigitReading.Accepted(first.digit, first.confidence, ranked, scored)
            else DigitReading.Unreadable(ranked, scored)
        }
        val margin = when {
            setOf(first.digit, second.digit) in confusablePairs -> CONFUSABLE_MARGIN
            scored -> MARGIN
            else -> MARGIN_UNSCORED
        }
        return if (first.confidence >= acceptThreshold(scored) && first.confidence - second.confidence >= margin)
            DigitReading.Accepted(first.digit, first.confidence, ranked, scored)
        else DigitReading.Ask(minOf(first.digit, second.digit), maxOf(first.digit, second.digit), ranked, scored)
    }
}
