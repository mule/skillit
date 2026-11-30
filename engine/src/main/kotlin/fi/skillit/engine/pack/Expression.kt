package fi.skillit.engine.pack

/**
 * Integer arithmetic used to recompute stored answers: ASCII digits, `+ - * /`, parentheses and ASCII spaces.
 * `×`, `·` and `:` (the Finnish school division sign) are accepted too. Division must be exact; every value,
 * including intermediate ones, must fit an Int.
 */
class Expression private constructor(private val tree: Node, private val tokens: List<Token>) {
    val value: Int get() = tree.value

    /**
     * Intermediate results in Finnish school order, one reduction per step: the innermost (first-closing)
     * parentheses first; inside a group, multiplication and division left to right, then addition and
     * subtraction left to right. Parentheses that hold a single number are dropped without a step.
     * `30 + 5 * (3 + 6)` gives `[9, 45, 75]`. A bare number gives `[value]`.
     */
    fun steps(): List<Int> = reductions().map { it.result }.ifEmpty { listOf(value) }

    /** The multiplications done on the way, as operand pairs in the order of [steps]: `2 * (3 + 4)` gives `[(2, 7)]`. */
    fun products(): List<Pair<Int, Int>> = reductions().filter { it.op == '*' }.map { it.a.value to it.b.value }

    /**
     * What each of [steps] calculates, in display form, one per step. A number that is an earlier step's
     * result is shown as that row, "(1.)", never as its value, so the guidance does not give away the
     * earlier answers: `2 * 30 - (28 + 12)` gives "28 + 12", "2 · 30", "(2.) - (1.)".
     * Empty for a bare number. Uses the same school order as [steps].
     */
    fun stepCalculations(): List<String> = reductions().map { r ->
        val op = when (r.op) { '*' -> '·'; '/' -> ':'; else -> r.op }
        fun operand(n: Token.Num) = n.step?.let { "(${it + 1}.)" } ?: "${n.value}"
        "${operand(r.a)} $op ${operand(r.b)}"
    }

    /**
     * True when a child could correctly reach the answer by doing the steps in another order than [steps]:
     * two separate parentheses ((180 - 150) · (60 - 10)), or a chain of multiplications or additions where a
     * later pair can go first (9 · 7 · 8). Such items always show what each step calculates, because the
     * step check expects the school order.
     */
    fun hasOtherValidOrders(): Boolean {
        val work = tokens.toMutableList()
        while (work.size > 1) {
            // Innermost groups: spans between "(" and its ")" with no parentheses inside, or the whole list.
            val groups = mutableListOf<IntRange>()
            var open = -1
            work.forEachIndexed { i, t ->
                if (t == Token.Open) open = i
                if (t == Token.Close && open >= 0) { groups += (open + 1) until i; open = -1 }
            }
            if (work.none { it == Token.Open }) groups += work.indices
            var choices = 0
            for (g in groups) {
                val ops = g.filter { work[it] is Token.Op }.map { (work[it] as Token.Op).symbol }
                if (ops.isEmpty()) continue
                // Runs of · and : separated by + or -: each run can be worked on independently of the others.
                val runs = ops.joinToString("").split('+', '-').filter { it.isNotEmpty() }
                // Inside a run (or among + and - when there is no · or :), only * and + can be regrouped;
                // with : or - only the leftmost operation is right.
                fun options(run: String) = if (run.all { it in "*+" }) run.length else 1
                choices += if (runs.isNotEmpty()) runs.sumOf { options(it) } else options(ops.joinToString(""))
            }
            if (choices > 1) return true
            if (!reduceOnce(work)) break
        }
        return false
    }

    /** True when some multiplication on the way is not a mental one ([isMentalProduct]): a column helps. */
    fun needsColumn(): Boolean = products().any { (a, b) -> !isMentalProduct(a, b) }

    /** A piece of an [unfold] line: [active] is calculated next, [result] was just calculated (a piece can be both). */
    data class Piece(val text: String, val active: Boolean = false, val result: Boolean = false)

    /**
     * The calculation as the child writes it in the book, one line per step in school order: each line marks the part
     * calculated next, and the following line shows its result in its place. The last line is the answer alone.
     * `1200 - 2 * (200 + 300)` gives `1200 - 2 · [(200 + 300)]`, `1200 - [2 · {500}]`, `[1200 - {1000}]`, `{200}`
     * ([...] active, {...} result).
     * A bare number gives one line.
     */
    fun unfold(): List<List<Piece>> {
        val work = tokens.toMutableList()
        var fresh = -1 // index in work of the last result
        fun collapse() { // "(n)" -> "n", keeping track of the fresh result
            var i = 0
            while (i + 2 < work.size) {
                if (work[i] == Token.Open && work[i + 1] is Token.Num && work[i + 2] == Token.Close) {
                    work.removeAt(i + 2); work.removeAt(i)
                    if (fresh == i + 1) fresh = i else if (fresh > i + 2) fresh -= 2
                    i = maxOf(0, i - 1) // "((n))": the outer pair is now around a single number too
                } else i++
            }
        }
        fun text(t: Token) = when (t) {
            is Token.Num -> "${t.value}"
            is Token.Op -> when (t.symbol) { '*' -> "·"; '/' -> ":"; else -> "${t.symbol}" }
            Token.Open -> "("
            Token.Close -> ")"
        }
        val lines = mutableListOf<List<Piece>>()
        collapse()
        while (work.size > 1) {
            val close = work.indexOfFirst { it == Token.Close }
            val open = if (close < 0) -1 else (close - 1 downTo 0).first { work[it] == Token.Open }
            val segment = (open + 1) until (if (close < 0) work.size else close)
            val op = segment.firstOrNull { (work[it] as? Token.Op)?.symbol?.let { s -> s in MUL_DIV } == true }
                ?: segment.first { work[it] is Token.Op }
            // A whole parenthesis that becomes one number is marked with its parentheses.
            val active = if (open >= 0 && segment.first == op - 1 && segment.last == op + 1) open..close else (op - 1)..(op + 1)
            lines += work.mapIndexed { i, t ->
                Piece(text(t), active = i in active, result = i == fresh)
            }
            val result = apply((work[op] as Token.Op).symbol, (work[op - 1] as Token.Num).value, (work[op + 1] as Token.Num).value)
            repeat(3) { work.removeAt(op - 1) }
            work.add(op - 1, Token.Num(result))
            fresh = op - 1
            collapse()
        }
        lines += listOf(Piece(text(work.single()), result = lines.isNotEmpty()))
        return lines
    }

    /** One school-order reduction of [work] in place (same rule as [reductions]); false when nothing is left to do. */
    private fun reduceOnce(work: MutableList<Token>): Boolean {
        val close = work.indexOfFirst { it == Token.Close }
        val open = if (close < 0) -1 else (close - 1 downTo 0).first { work[it] == Token.Open }
        val from = open + 1
        val to = if (close < 0) work.size else close
        if (to - from == 1) { work.removeAt(close); work.removeAt(open); return true }
        val segment = from until to
        val op = segment.firstOrNull { (work[it] as? Token.Op)?.symbol?.let { s -> s in MUL_DIV } == true }
            ?: segment.firstOrNull { work[it] is Token.Op } ?: return false
        val result = apply((work[op] as Token.Op).symbol, (work[op - 1] as Token.Num).value, (work[op + 1] as Token.Num).value)
        repeat(3) { work.removeAt(op - 1) }
        work.add(op - 1, Token.Num(result))
        return true
    }

    private class Reduction(val a: Token.Num, val op: Char, val b: Token.Num, val result: Int)

    private fun reductions(): List<Reduction> {
        val work = tokens.toMutableList()
        val steps = mutableListOf<Reduction>()
        while (work.size > 1) {
            val close = work.indexOfFirst { it == Token.Close }
            val open = if (close < 0) -1 else (close - 1 downTo 0).first { work[it] == Token.Open }
            val from = open + 1
            val to = if (close < 0) work.size else close
            if (to - from == 1) { // "(n)" -> "n"
                work.removeAt(close); work.removeAt(open); continue
            }
            val segment = from until to
            val op = segment.firstOrNull { (work[it] as? Token.Op)?.symbol?.let { s -> s in MUL_DIV } == true }
                ?: segment.first { work[it] is Token.Op }
            val a = work[op - 1] as Token.Num
            val b = work[op + 1] as Token.Num
            val symbol = (work[op] as Token.Op).symbol
            val result = apply(symbol, a.value, b.value)
            repeat(3) { work.removeAt(op - 1) }
            work.add(op - 1, Token.Num(result, step = steps.size))
            steps += Reduction(a, symbol, b, result)
        }
        return steps
    }

    /** The operands of a pure multiplication chain such as `2 * 3 * 4`, or null for anything else. */
    fun factors(): List<Int>? = tree.factors()

    private sealed interface Node {
        val value: Int
        data class Number(override val value: Int) : Node
        data class Binary(val op: Char, val left: Node, val right: Node) : Node {
            override val value: Int = apply(op, left.value, right.value)
        }
        fun factors(): List<Int>? = when {
            this is Binary && op == '*' -> {
                val l = if (left is Number) listOf(left.value) else left.factors()
                val r = if (right is Number) listOf(right.value) else right.factors()
                if (l == null || r == null) null else l + r
            }
            else -> null
        }
    }

    private sealed interface Token {
        /** [step]: the index of the step that produced this number, or null for a number written in the expression. */
        data class Num(val value: Int, val step: Int? = null) : Token
        data class Op(val symbol: Char) : Token
        data object Open : Token
        data object Close : Token
    }

    companion object {
        const val MAX_LENGTH = 200
        const val MAX_DEPTH = 16

        /** Exactly the schema's alphabet: ASCII digits and space only, so no Unicode digit or space can hide in a number. */
        const val ALPHABET = "0123456789+-*/():×· "
        private const val MUL_DIV = "*/"

        /**
         * A product done in the head: with the trailing zeros taken off, both factors are single digits, as in the
         * book's 2 · 30, 500 · 6 and 50 · 20. 2 · 37 or 70 · 15 need column multiplication.
         */
        fun isMentalProduct(a: Int, b: Int): Boolean {
            fun strip(n: Int): Int { var x = n; while (x >= 10 && x % 10 == 0) x /= 10; return x }
            return strip(a) <= 9 && strip(b) <= 9
        }

        /** Throws [IllegalArgumentException] for anything that is not a valid exact integer expression. */
        fun parse(text: String): Expression {
            val parser = Parser(normalize(text))
            val tree = parser.expression()
            require(parser.atEnd()) { "Unexpected '${parser.rest()}'" }
            return Expression(tree, parser.tokens)
        }

        private fun normalize(text: String): String {
            require(text.length <= MAX_LENGTH) { "Expression is too long" }
            require(text.all { it in ALPHABET }) { "Only digits, + - * / ( ) × · : and spaces are allowed" }
            require(!Regex("[0-9] +[0-9]").containsMatchIn(text)) { "Space inside a number" }
            return text.replace('×', '*').replace('·', '*').replace(':', '/').replace(" ", "")
        }

        private fun apply(op: Char, a: Int, b: Int): Int {
            val result: Long = when (op) {
                '+' -> a.toLong() + b
                '-' -> a.toLong() - b
                '*' -> a.toLong() * b
                '/' -> { require(b != 0 && a % b == 0) { "$a / $b is not exact" }; a.toLong() / b }
                else -> throw IllegalArgumentException("Unknown operator $op")
            }
            require(result in Int.MIN_VALUE..Int.MAX_VALUE) { "Value out of range" }
            return result.toInt()
        }
    }

    /** Recursive descent with bounded nesting; also records the tokens so [steps] follows the written grouping. */
    private class Parser(val s: String) {
        var i = 0
        var depth = 0
        val tokens = mutableListOf<Token>()
        fun atEnd() = i == s.length
        fun rest() = s.substring(i)
        fun expression(): Node = chain("+-") { term() }
        fun term(): Node = chain("*/") { factor() }
        private inline fun chain(ops: String, next: () -> Node): Node {
            var left = next()
            while (!atEnd() && s[i] in ops) {
                val op = s[i++]
                tokens += Token.Op(op)
                left = Node.Binary(op, left, next())
            }
            return left
        }
        fun factor(): Node {
            require(!atEnd()) { "Expression ends too early" }
            if (s[i] == '(') {
                // Bounded so a hostile pack cannot overflow the stack (an Error the validator would not catch).
                require(++depth <= MAX_DEPTH) { "Parentheses nested too deeply" }
                i++; tokens += Token.Open
                val inner = expression()
                depth--
                require(!atEnd() && s[i] == ')') { "Missing ')'" }
                i++; tokens += Token.Close
                return inner
            }
            val start = i
            while (!atEnd() && s[i] in '0'..'9') i++
            require(i > start && i - start <= 9) { "Expected a number at '${rest()}'" }
            return Node.Number(s.substring(start, i).toInt()).also { tokens += Token.Num(it.value) }
        }
    }
}
