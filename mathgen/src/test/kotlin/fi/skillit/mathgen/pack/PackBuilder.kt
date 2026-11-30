package fi.skillit.mathgen.pack

import fi.skillit.engine.pack.Expression.Companion.isMentalProduct
import fi.skillit.engine.AnswerSpec
import fi.skillit.engine.PackLimits
import fi.skillit.engine.pack.*
import fi.skillit.mathgen.GeneratedExercise
import fi.skillit.mathgen.MathGen
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.Random

/** One built item with what the preview needs: where it came from and the generator's difficulty metadata. */
class BuiltItem(val unitId: String, val source: String, val exercise: PackExercise, val generated: GeneratedExercise?)

class BuiltPack(val pack: ContentPack, val items: List<BuiltItem>) {
    /** The bundled file's exact content; deterministic for a given spec. */
    val json: String get() = ContentPack.encode(pack) + "\n"
}

/**
 * Deterministic pack builder (#23). Every answer comes from `MathGen.generate` or from an engine expression;
 * nothing numeric is written by hand. The finished pack is validated with [MathGen.parsePack] (answers
 * recomputed, prompt numbers bound to the generator) plus [problems] for expression-only items.
 */
object PackBuilder {
    /** Draw attempts per item before giving up: a spec whose ranges cannot give enough unique items fails loudly. */
    const val MAX_ATTEMPTS = 500

    fun build(spec: PackSpec): BuiltPack {
        val seen = HashSet<String>()
        val items = mutableListOf<BuiltItem>()
        val units = spec.units.mapIndexed { u, unit ->
            val built = unit.entries.flatMapIndexed { e, entry ->
                List(entry.count) { i ->
                    (0 until MAX_ATTEMPTS).firstNotNullOfOrNull { attempt ->
                        val seed = mix(spec.seed, u.toLong(), e.toLong(), i.toLong(), attempt.toLong())
                        make(unit, entry, i, seed)?.takeIf { seen.add(key(it.exercise)) }
                    } ?: throw IllegalArgumentException("${unit.id} entry $e item $i: no new unique item in $MAX_ATTEMPTS draws")
                }
            }
            require(built.size in unit.minItems..PackLimits.EXERCISES) {
                "${unit.id} has ${built.size} items, needs ${unit.minItems}..${PackLimits.EXERCISES}"
            }
            items += built
            PackUnit(unit.id, unit.title, SourceRef(spec.chapter, unit.lesson, unit.pages), built.map { it.exercise })
        }
        val pack = ContentPack(ContentPack.SCHEMA, spec.id, "math", spec.grade, spec.version, spec.title,
            sourceRef = SourceRef(spec.chapter), units = units)
        val result = BuiltPack(pack, items)
        validate(result.json)
        return result
    }

    /** The gate before preview and bundling: throws listing every problem. */
    fun validate(text: String): ContentPack = MathGen.parsePack(text).also { pack ->
        val problems = problems(pack)
        require(problems.isEmpty()) { problems.joinToString("\n") }
    }

    /**
     * Checks [MathGen.parsePack] cannot make for items without a generator: the prompt's numbers must be exactly
     * the expression's numbers, so a language pass cannot change a number in a step item either.
     */
    fun problems(pack: ContentPack): List<String> = pack.units.flatMap { unit ->
        unit.exercises.mapNotNull { ex ->
            when {
                ex.generator != null -> null
                ex.expression == null -> "${unit.id}/${ex.id}: no generator and no expression"
                integers(ex.prompt) != integers(ex.expression!!) -> "${unit.id}/${ex.id}: prompt numbers differ from the expression"
                '*' in ex.prompt || '/' in ex.prompt -> "${unit.id}/${ex.id}: prompt must use · and :"
                else -> null
            }
        }
    }

    private fun make(unit: UnitSpec, entry: Entry, index: Int, seed: Long): BuiltItem? = when (entry) {
        is Entry.Family -> {
            val g = MathGen.generate(GeneratorRef(entry.family, entry.paramsFor(index), seed))
            val ex = g.exercise.copy(hint = entry.hint ?: g.exercise.hint, explanation = explain(g.exercise))
            BuiltItem(unit.id, entry.family, ex, g)
        }
        is Entry.FromTemplate -> fromTemplate(unit, entry.template, seed)
    }

    /** Null when this draw breaks a rule (non-exact division, slot out of range, negative step); the caller redraws. */
    private fun fromTemplate(unit: UnitSpec, t: Template, seed: Long): BuiltItem? {
        val rng = Random(seed)
        val slots = LinkedHashMap<String, Int>()
        try {
            t.slots.forEach { (name, s) ->
                slots[name] = s.derived?.let { Expression.parse(substitute(it, slots)).value }
                    ?: (s.min + s.step * rng.nextInt((s.max - s.min) / s.step + 1))
            }
            val expression = substitute(t.expression, slots)
            val parsed = Expression.parse(expression)
            if (parsed.value !in t.minAnswer..t.maxAnswer || parsed.steps().any { it < 0 }) return null
            if (t.mentalProducts && !parsed.products().all { (a, b) -> isMentalProduct(a, b) }) return null
            return when (t.kind) {
                Template.Kind.WORD -> {
                    val used = slots.filterKeys { "{$it}" in t.text!! || "{$it}" in t.expression }
                    val params = buildJsonObject {
                        put("slots", buildJsonObject { used.forEach { (k, v) -> put(k, v) } })
                        put("text", t.text)
                        put("expression", t.expression)
                    }
                    val g = MathGen.generate(GeneratorRef("word", params, seed))
                    BuiltItem(unit.id, t.name, g.exercise.copy(hint = t.hint, explanation = explain(g.exercise)), g)
                }
                Template.Kind.STEPS -> {
                    if (parsed.steps().size > 10) return null
                    val ex = PackExercise("${unit.id}-steps-${java.lang.Long.toUnsignedString(seed, 36)}",
                        "Laske vaiheittain: ${display(expression)}", t.hint, "", AnswerSpec.Steps(parsed.steps()), expression)
                    BuiltItem(unit.id, t.name, ex.copy(explanation = explain(ex)), null)
                }
            }
        } catch (e: IllegalArgumentException) {
            return null
        }
    }

    /** Explanation shown after the child answers: the calculation with its computed result. */
    private fun explain(ex: PackExercise): String {
        val expr = ex.expression?.let(::display)
        return when (val a = ex.answer) {
            is AnswerSpec.Numeric -> "$expr = ${a.expected}"
            is AnswerSpec.Steps -> "$expr: välitulokset ${a.values.joinToString(", ")}. Vastaus ${a.values.last()}."
            is AnswerSpec.ColumnMultiplication -> "$expr = ${Expression.parse(ex.expression!!).value}"
            is AnswerSpec.MissingFactor -> "Puuttuva luku on ${a.expected}: ${a.factors.map { it ?: a.expected }.joinToString(" · ")} = ${a.product}"
            else -> ex.explanation
        }
    }

    private fun key(ex: PackExercise) = ex.prompt + "|" + ex.answer

    internal fun integers(text: String) = Regex("[0-9]+").findAll(text).map { it.value }.toList()
    internal fun display(text: String) = text.replace('*', '·').replace('/', ':')

    private fun substitute(template: String, slots: Map<String, Int>): String =
        Regex("\\{([a-z][a-z0-9]{0,15})}").replace(template) { m ->
            requireNotNull(slots[m.groupValues[1]]) { "Unknown slot ${m.groupValues[1]}" }.toString()
        }.also { require('{' !in it && '}' !in it) { "Malformed placeholder in $template" } }

    /** SplitMix-style mixing: spreads (spec seed, unit, entry, item, attempt) over the whole Long range. */
    internal fun mix(vararg parts: Long): Long = parts.fold(0x2545F4914F6CDD1DL) { h, p ->
        var z = (h xor p) * -0x61c8864680b583ebL
        z = (z xor (z ushr 30)) * -0x40a7b4f2c2a8a5b5L
        z xor (z ushr 31)
    }
}

