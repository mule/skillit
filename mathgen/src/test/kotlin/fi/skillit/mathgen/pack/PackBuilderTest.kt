package fi.skillit.mathgen.pack

import fi.skillit.engine.AnswerSpec
import fi.skillit.engine.pack.ContentPack
import fi.skillit.engine.pack.Expression
import fi.skillit.mathgen.MathGen
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class PackBuilderTest {
    private val specFile = File(System.getProperty("packSpec"))
    private val bundledFile = File(System.getProperty("bundledPack"))
    private val spec by lazy { PackSpec.parse(specFile.readText()) }
    private val built by lazy { PackBuilder.build(spec) }

    @Test fun bundledPackIsExactlyTheBuildOfTheSpec() {
        assertTrue("$bundledFile missing: run :mathgen:buildPack", bundledFile.exists())
        assertEquals("Bundled pack is stale: run :mathgen:buildPack", built.json, bundledFile.readText())
    }

    @Test fun buildIsDeterministic() {
        assertEquals(built.json, PackBuilder.build(PackSpec.parse(specFile.readText())).json)
    }

    @Test fun bundledPackPassesParsePackAndSchema() {
        val text = bundledFile.readText()
        val pack = MathGen.parsePack(text)
        assertEquals(emptyList<String>(), PackBuilder.problems(pack))
        val schemaFile = specFile.parentFile.parentFile.resolve("pack.v1.json")
        val schema = com.networknt.schema.JsonSchemaFactory.getInstance(com.networknt.schema.SpecVersion.VersionFlag.V202012)
            .getSchema(schemaFile.readText())
        assertEquals(emptySet<Any>(), schema.validate(com.fasterxml.jackson.databind.ObjectMapper().readTree(text)))
    }

    @Test fun poolsAreLargerThanASession() {
        val sizes = built.pack.units.associate { it.id to it.exercises.size }
        assertEquals(listOf("l14", "l18", "l19", "l20", "l21", "l22", "l26", "l27"), sizes.keys.toList())
        sizes.forEach { (id, n) -> assertTrue("$id has $n", n >= if (id == "l20" || id == "l21") 40 else 30) }
        built.pack.units.forEach { assertEquals(2, it.sourceRef?.chapter) }
    }

    @Test fun everyAnswerComesFromMathgenOrAnExpression() {
        built.pack.units.flatMap { it.exercises }.forEach { ex ->
            val gen = ex.generator
            if (gen != null) {
                assertTrue(gen.family in MathGen.families)
                assertEquals(ex.id, MathGen.recomputers.getValue(gen.family).recompute(gen), ex.answer)
            } else {
                assertTrue(ex.id, ex.answer is AnswerSpec.Steps)
                assertEquals(ex.id, fi.skillit.engine.pack.Expression.parse(ex.expression!!).steps(), (ex.answer as AnswerSpec.Steps).values)
            }
        }
        val prompts = built.pack.units.flatMap { it.exercises }.map { it.prompt + it.answer }
        assertEquals("duplicate items", prompts.size, prompts.toSet().size)
    }

    @Test fun committedFilesHoldNoNotesAboutTheChild() {
        val forbidden = Regex("(?i)lapsi|lapse|heikk|virhe|analyysi|child|weak|mistake|error")
        listOf(specFile.readText(), bundledFile.readText()).forEach { text ->
            assertNull(forbidden.find(text)?.value, forbidden.find(text))
        }
    }

    @Test fun languagePassMayRewordButNotRenumber() {
        val pack = ContentPack.parse(built.json, MathGen.recomputers)
        val steps = pack.units.flatMap { it.exercises }.first { it.generator == null }
        val word = pack.units.flatMap { it.exercises }.first { it.generator?.family == "word" }
        fun with(target: fi.skillit.engine.pack.PackExercise, prompt: String) = ContentPack.encode(pack.copy(units = pack.units.map { u ->
            u.copy(exercises = u.exercises.map { if (it.id == target.id) it.copy(prompt = prompt) else it })
        }))
        // Rewording without touching numbers is fine.
        PackBuilder.validate(with(word, word.prompt.replace("Paljonko", "Kuinka paljon").replace("Montako", "Kuinka monta")))
        PackBuilder.validate(with(steps, steps.prompt.replace("Laske vaiheittain", "Laske välivaiheet")))
        // A changed number is rejected in both kinds.
        val bump = { p: String -> Regex("[0-9]+").find(p)!!.let { m -> p.replaceRange(m.range, (m.value.toInt() + 1).toString()) } }
        assertThrows(IllegalArgumentException::class.java) { PackBuilder.validate(with(word, bump(word.prompt))) }
        assertThrows(IllegalArgumentException::class.java) { PackBuilder.validate(with(steps, bump(steps.prompt))) }
        assertThrows(IllegalArgumentException::class.java) { PackBuilder.validate(with(steps, steps.prompt.replace("·", "*"))) }
    }

    @Test fun specIsStrict() {
        val text = specFile.readText()
        assertThrows(IllegalArgumentException::class.java) { PackSpec.parse(text.replaceFirst("\"minItems\"", "\"minItem\"")) }
        assertThrows(IllegalArgumentException::class.java) { PackSpec.parse(text.replaceFirst("\"template\": \"money-left\"", "\"template\": \"nope\"")) }
        // Unknown mathgen knob: mathgen rejects it, so the build fails instead of silently ignoring it.
        assertThrows(IllegalArgumentException::class.java) {
            PackBuilder.build(PackSpec.parse(text.replaceFirst("\"params\": {\"size\": 3}", "\"params\": {\"size\": 3, \"colour\": 1}")))
        }
        // A pool that cannot reach its minimum fails loudly.
        assertThrows(IllegalArgumentException::class.java) {
            PackBuilder.build(PackSpec.parse(text.replaceFirst("\"minItems\": 30", "\"minItems\": 99")))
        }
        // A template whose ranges can never satisfy its answer limits fails after bounded redraws.
        assertThrows(IllegalArgumentException::class.java) {
            PackBuilder.build(PackSpec.parse(text.replaceFirst("\"hint\": \"Kerro ensin. Vähennä vasta sitten.\"",
                "\"hint\": \"Kerro ensin. Vähennä vasta sitten.\", \"minAnswer\": 5000")))
        }
    }

    @Test fun arrayParamsCycleThroughValues() {
        val tables = built.items.filter { it.unitId == "l14" && it.source == "tables" }.map { it.exercise.generator!!.params["table"].toString() }
        assertEquals(listOf("4", "6", "7", "8", "9", "2", "3", "5", "10", "4", "8", "9"), tables)
    }

    @Test fun previewShowsEveryItemAndEscapesText() {
        val html = PackPreview.render(built, "# Otsikko\n\n- **tärkeä** <script>\n\n| a | b |\n| --- | --- |\n| 1 | 2 |\n")
        built.pack.units.flatMap { it.exercises }.forEach { assertTrue(it.id, html.contains(it.id)) }
        assertFalse(html.contains("<script>"))
        assertTrue(html.contains("<b>tärkeä</b> &lt;script&gt;"))
        assertTrue(html.contains("<td>1</td><td>2</td>"))
        val noAnalysis = PackPreview.render(built, null)
        assertFalse(noAnalysis.contains("Heikot kohdat"))
    }

    /** MathCourse ends every lesson with a reward word, so every unit needs letter-code items. */
    @Test fun everyUnitHasARewardWord() {
        built.pack.units.forEach { unit ->
            assertTrue(unit.id, unit.exercises.count { it.generator?.family == "letter-code" } >= 2)
        }
    }

    /**
     * Step problems in lessons 22 and 27 (book pp. 88-89, 108) multiply in the head: 2 · 30, 500 · 6, 50 · 20, 5 · (3 + 6).
     * In lesson 22 the word problems do too. Bigger products are column items or word problems where the book gives a grid.
     */
    @Test fun lessons22And27StepProblemsUseMentalProducts() {
        val mental = built.items.filter {
            (it.unitId == "l22" && it.source !in setOf("column", "letter-code")) ||
                (it.unitId == "l27" && it.exercise.answer is AnswerSpec.Steps)
        }
        assertTrue(mental.count { it.unitId == "l22" } >= 20)
        assertTrue(mental.count { it.unitId == "l27" } >= 9)
        mental.forEach { item ->
            val products = Expression.parse(item.exercise.expression!!).products()
            assertTrue("${item.exercise.id}: ${item.exercise.expression}", products.all { (a, b) -> isMentalProduct(a, b) })
        }
    }

    @Test fun mentalProductsAreRoundTableFacts() {
        assertTrue(isMentalProduct(2, 30)); assertTrue(isMentalProduct(500, 6)); assertTrue(isMentalProduct(50, 20)); assertTrue(isMentalProduct(9, 9))
        assertFalse(isMentalProduct(2, 37)); assertFalse(isMentalProduct(70, 15)); assertFalse(isMentalProduct(8, 16)); assertFalse(isMentalProduct(2, 550))
    }

    @Test fun columnAndTensHintsMatchEachItem() {
        built.items.forEach { item ->
            val g = item.generated ?: return@forEach
            when (item.source) {
                "column" -> assertEquals(item.exercise.id, fi.skillit.mathgen.MathGen.columnHint(g.carries), item.exercise.hint)
                "column-tens" -> assertEquals(item.exercise.id, fi.skillit.mathgen.MathGen.columnHint(g.carries, tens = true), item.exercise.hint)
                "tens-hundreds" -> {
                    val p = item.exercise.generator!!.params
                    val zeros = p["zeros"]?.toString()?.toInt() ?: 1
                    val split = p["split"]?.toString() == "true"
                    assertEquals(item.exercise.id, fi.skillit.mathgen.MathGen.tensHundredsHint(zeros, split), item.exercise.hint)
                }
            }
        }
        assertFalse(built.json.contains("sulut"))
    }
}
