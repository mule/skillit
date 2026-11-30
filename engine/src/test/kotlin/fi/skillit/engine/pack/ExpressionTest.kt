package fi.skillit.engine.pack

import org.junit.Assert.*
import org.junit.Test

class ExpressionTest {
    @Test fun schoolOrderOfOperations() {
        assertEquals(23, Expression.parse("3 + 4 * 5").value)
        assertEquals(listOf(20, 23), Expression.parse("3 + 4 * 5").steps())
        assertEquals(listOf(6, 20, 26), Expression.parse("2 · 3 + 4 × 5").steps())
        assertEquals(listOf(7, 35), Expression.parse("(3 + 4) * 5").steps())
        assertEquals(listOf(6, 2), Expression.parse("10 - 4 - 4").let { listOf(it.steps()[0], it.value) })
        assertEquals(4, Expression.parse("24 : 3 : 2").value)
        assertEquals(listOf(42), Expression.parse("42").steps())
    }

    @Test fun stepsFollowFinnishSchoolOrderOneReductionAtATime() {
        val cases = mapOf(
            "1 + 2 + 3 * 4" to listOf(12, 3, 15),
            "3 + 4 * 5 + 6 * 7" to listOf(20, 42, 23, 65),
            "30 + 5 * (3 + 6)" to listOf(9, 45, 75),
            "2 * (10 - 4) + 1" to listOf(6, 12, 13),
            "48 : (2 + 6) - 3" to listOf(8, 6, 3),
            "100 - (2 * (3 + 4))" to listOf(7, 14, 86),
            "(1 + 2) * (3 + 4)" to listOf(3, 7, 21),
            "(1 + 2) + 3 * 4" to listOf(3, 12, 15), // written parentheses are kept, not re-derived
            "12 : 3 * 2 + 1" to listOf(4, 8, 9),
            "20 - 6 - 4" to listOf(14, 10),
            "(7)" to listOf(7),
            "((2 + 3))" to listOf(5),
        )
        cases.forEach { (text, steps) ->
            val expression = Expression.parse(text)
            assertEquals(text, steps, expression.steps())
            assertEquals(text, steps.last(), expression.value)
        }
    }

    @Test fun factorsOnlyForPureProducts() {
        assertEquals(listOf(2, 3, 4), Expression.parse("2 * 3 * 4").factors())
        assertEquals(listOf(2, 3, 4), Expression.parse("2 * (3 * 4)").factors())
        assertNull(Expression.parse("2 * 3 + 1").factors())
        assertNull(Expression.parse("7").factors())
    }

    @Test fun rejectsInexactOrMalformedInput() {
        listOf("7 / 2", "1 / 0", "", "3 +", "(1 + 2", "1 + 2)", "x", "1 2", "9999999999", "99999 * 99999").forEach {
            assertThrows("'$it'", IllegalArgumentException::class.java) { Expression.parse(it) }
        }
        // Only the schema alphabet: no Unicode spaces or digits that could hide a different number.
        listOf("7\u00A08", "7\u20038", "7\u30008", "7\t8", "\u0663+\u0664", "\uFF17\uFF18", "7\u00A0+ 8", "7 + 8\n", "7^2", "7 % 2").forEach {
            assertThrows("'$it'", IllegalArgumentException::class.java) { Expression.parse(it) }
        }
        assertEquals(15, Expression.parse(" 7 + 8 ").value)
        // Int.MIN_VALUE / -1 overflows Int; it must be rejected, not wrap.
        assertEquals(Int.MIN_VALUE, Expression.parse("(0-999999999-999999999-147483650)").value)
        assertThrows(IllegalArgumentException::class.java) { Expression.parse("(0-999999999-999999999-147483650)/(0-1)") }
        assertEquals(1, Expression.parse("(".repeat(16) + "1" + ")".repeat(16)).value)
        assertThrows(IllegalArgumentException::class.java) { Expression.parse("(".repeat(17) + "1" + ")".repeat(17)) }
        assertThrows(IllegalArgumentException::class.java) { Expression.parse("(".repeat(100_000)) }
        assertThrows(IllegalArgumentException::class.java) { Expression.parse("1+".repeat(100) + "1") }
    }

    @Test fun stepCalculationsDescribeEachStepInSchoolOrder() {
        assertEquals(listOf("28 + 12", "2 · 30", "(2.) - (1.)"), Expression.parse("2 * 30 - (28 + 12)").stepCalculations())
        assertEquals(listOf("200 + 300", "2 · (1.)", "1200 - (2.)"), Expression.parse("1200 - 2 * (200 + 300)").stepCalculations())
        assertEquals(listOf("3 + 6", "5 · (1.)", "30 + (2.)"), Expression.parse("30 + 5 * (3 + 6)").stepCalculations())
        // Earlier results are never printed: the guidance must not give the answers away.
        assertEquals(listOf("2 + 2", "11 · 4", "(2.) · (1.)", "2 + (3.)"), Expression.parse("2 + 11 * 4 * (2 + 2)").stepCalculations())
        assertEquals(listOf("40 : 2"), Expression.parse("(40) / 2").stepCalculations())
        assertEquals(emptyList<String>(), Expression.parse("7").stepCalculations())
        listOf("2 * 30 - (28 + 12)", "1 + 2 * 3 - 4", "(140 - 90) * (100 - 80)").forEach {
            assertEquals(it, Expression.parse(it).steps().size, Expression.parse(it).stepCalculations().size)
        }
    }

    @Test fun productsListEachMultiplicationWithItsOperands() {
        assertEquals(listOf(2 to 500), Expression.parse("1200 - 2 * (200 + 300)").products())
        assertEquals(listOf(50 to 20), Expression.parse("(140 - 90) * (100 - 80)").products())
        assertEquals(listOf(9 to 7, 63 to 8), Expression.parse("9 * 7 * 8").products())
        assertEquals(emptyList<Pair<Int, Int>>(), Expression.parse("28 + 12").products())
    }

    @Test fun mentalProductsAreRoundTableFacts() {
        assertTrue(Expression.isMentalProduct(2, 30)); assertTrue(Expression.isMentalProduct(500, 6))
        assertTrue(Expression.isMentalProduct(50, 20)); assertTrue(Expression.isMentalProduct(9, 9))
        assertFalse(Expression.isMentalProduct(2, 37)); assertFalse(Expression.isMentalProduct(70, 15))
        assertFalse(Expression.isMentalProduct(8, 16)); assertFalse(Expression.isMentalProduct(2, 550))
        assertTrue(Expression.parse("30 + 4 * 26").needsColumn())
        assertFalse(Expression.parse("1200 - 2 * (200 + 300)").needsColumn())
    }

    private fun show(lines: List<List<Expression.Piece>>) = lines.map { line ->
        line.joinToString(" ") { p -> (if (p.result) "{${p.text}}" else p.text).let { if (p.active) "[$it]" else it } }
    }

    @Test fun unfoldMarksTheNextPartAndShowsEachResultInItsPlace() {
        assertEquals(listOf("1200 - 2 · [(] [200] [+] [300] [)]", "1200 - [2] [·] [{500}]", "[1200] [-] [{1000}]", "{200}"),
            show(Expression.parse("1200 - 2 * (200 + 300)").unfold()))
        assertEquals(listOf("30 + 5 · [(] [3] [+] [6] [)]", "30 + [5] [·] [{9}]", "[30] [+] [{45}]", "{75}"),
            show(Expression.parse("30 + 5 * (3 + 6)").unfold()))
        assertEquals(listOf("[(] [140] [-] [90] [)] · ( 100 - 80 )", "{50} · [(] [100] [-] [80] [)]", "[50] [·] [{20}]", "{1000}"),
            show(Expression.parse("(140 - 90) * (100 - 80)").unfold()))
        assertEquals(listOf("[9] [·] [7] · 8", "[{63}] [·] [8]", "{504}"), show(Expression.parse("9 * 7 * 8").unfold()))
        assertEquals(listOf("7"), show(Expression.parse("7").unfold()))
        assertEquals(listOf("( [(] [2] [+] [3] [)] ) · 4", "[{5}] [·] [4]", "{20}"),
            show(Expression.parse("((2 + 3)) * 4").unfold()))
        // Same results, line by line, as the steps the board checks.
        val e = Expression.parse("2 * 30 - (28 + 12)")
        assertEquals(e.steps().map { "{$it}" }, e.unfold().drop(1).map { l -> l.single { it.result }.let { "{${it.text}}" } })
    }

    @Test fun otherValidOrdersAreDetected() {
        assertTrue(Expression.parse("(180 - 150) * (60 - 10)").hasOtherValidOrders())
        assertTrue(Expression.parse("5 + 9 * 7 * (7 + 1)").hasOtherValidOrders())
        assertTrue(Expression.parse("2 * 3 + 4 * 5").hasOtherValidOrders())
        assertFalse(Expression.parse("2 * 30 - (28 + 12)").hasOtherValidOrders())
        assertFalse(Expression.parse("8 * (18 - 13)").hasOtherValidOrders())
        assertFalse(Expression.parse("1200 - 2 * (200 + 300)").hasOtherValidOrders())
        assertFalse(Expression.parse("20 - 5 - 3").hasOtherValidOrders())
        assertTrue(Expression.parse("12 / 3 + 2 * 2").hasOtherValidOrders())
        assertTrue(Expression.parse("8 / 2 + 6 / 3").hasOtherValidOrders())
        assertFalse(Expression.parse("24 / 4 / 2").hasOtherValidOrders())
        assertFalse(Expression.parse("7").hasOtherValidOrders())
    }
}
