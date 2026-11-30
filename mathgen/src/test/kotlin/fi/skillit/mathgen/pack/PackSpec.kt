package fi.skillit.mathgen.pack

import kotlinx.serialization.json.*

/**
 * Pack spec (`content-schema/packs/<name>-spec.json`): what a chapter pack contains, as families, knob values,
 * item counts (the weighting) and word/step templates. Everything numeric in the pack is drawn from this spec
 * with a fixed seed and computed by `mathgen` or the engine's expression evaluator, so the same spec always
 * builds the same pack. The spec holds no notes about the child; only the counts reflect the weak spots.
 */
data class PackSpec(
    val id: String,
    val version: Int,
    val grade: Int,
    val chapter: Int,
    val title: String,
    val seed: Long,
    val templates: Map<String, Template>,
    val units: List<UnitSpec>,
) {
    companion object {
        fun parse(text: String): PackSpec = Reader(Json.parseToJsonElement(text).jsonObject, "spec").run {
            val templates = obj("templates").entries.associate { (name, value) ->
                require(Regex("[a-z][a-z0-9-]{0,40}").matches(name)) { "Invalid template name $name" }
                name to Template.read(name, Reader(value.jsonObject, "templates.$name"))
            }
            val units = arr("units").mapIndexed { i, unit -> UnitSpec.read(Reader(unit.jsonObject, "units[$i]"), templates) }
            require(units.isNotEmpty()) { "spec has no units" }
            PackSpec(str("id"), int("version"), int("grade"), int("chapter"), str("title"), long("seed"), templates, units)
                .also { done() }
        }
    }
}

data class UnitSpec(
    val id: String,
    val title: String,
    val lesson: Int,
    val pages: List<Int>,
    /** The pool must hold at least this many items (the session picks ~12 adaptively). */
    val minItems: Int,
    val entries: List<Entry>,
) {
    companion object {
        fun read(r: Reader, templates: Map<String, Template>): UnitSpec = with(r) {
            val entries = arr("items").mapIndexed { i, e -> Entry.read(Reader(e.jsonObject, "$path.items[$i]"), templates) }
            UnitSpec(str("id"), str("title"), int("lesson"), arr("pages").map { it.jsonPrimitive.int }, int("minItems"), entries)
                .also { done() }
        }
    }
}

sealed interface Entry {
    val count: Int

    /**
     * A `mathgen` family. A param given as a JSON array cycles through its values: item i uses value i mod size,
     * so `"table": [4, 6, 7, 8, 9]` spreads the items evenly over those tables.
     */
    data class Family(val family: String, val params: JsonObject, override val count: Int, val hint: String?) : Entry {
        fun paramsFor(index: Int): JsonObject = JsonObject(params.mapValues { (_, v) ->
            if (v is JsonArray) v[index % v.size] else v
        })
    }

    data class FromTemplate(val template: Template, override val count: Int) : Entry

    companion object {
        fun read(r: Reader, templates: Map<String, Template>): Entry = with(r) {
            val count = int("count").also { require(it in 1..100) { "$path.count must be 1..100" } }
            if (has("template")) {
                val name = str("template")
                FromTemplate(requireNotNull(templates[name]) { "$path: unknown template $name" }, count).also { done() }
            } else {
                val params = optObj("params") ?: JsonObject(emptyMap())
                params.forEach { (k, v) -> require(v !is JsonArray || v.isNotEmpty()) { "$path.params.$k is empty" } }
                Family(str("family"), params, count, optStr("hint")).also { done() }
            }
        }
    }
}

/** A slot is drawn from min..max in steps, or derived from earlier slots by an expression such as `{a} * {b}`. */
data class SlotSpec(val min: Int = 0, val max: Int = 0, val step: Int = 1, val derived: String? = null)

/**
 * `word`: a `mathgen` word item (numeric answer); `text` is the Finnish prompt with `{slot}` placeholders.
 * `steps`: a step-by-step calculation recomputed by the engine (`Expression.steps()`), shown as
 * "Laske vaiheittain: …"; it needs no generator because the stored expression is the answer's source.
 */
data class Template(
    val name: String,
    val kind: Kind,
    val slots: Map<String, SlotSpec>,
    val text: String?,
    val expression: String,
    val hint: String,
    val minAnswer: Int,
    val maxAnswer: Int,
    /** Every multiplication must be one a child does in their head (see [isMentalProduct]), never one that needs a column. */
    val mentalProducts: Boolean = false,
) {
    enum class Kind { WORD, STEPS }

    companion object {
        fun read(name: String, r: Reader): Template = with(r) {
            val kind = when (val k = str("kind")) { "word" -> Kind.WORD; "steps" -> Kind.STEPS; else -> bad("$path: kind $k") }
            val slots = obj("slots").entries.associate { (slot, value) ->
                require(Regex("[a-z][a-z0-9]{0,15}").matches(slot)) { "$path: invalid slot name $slot" }
                slot to when (value) {
                    is JsonPrimitive -> SlotSpec(derived = value.content.also { require(value.isString) { "$path.$slot" } })
                    else -> Reader(value.jsonObject, "$path.slots.$slot").run {
                        SlotSpec(int("min"), int("max"), optInt("step") ?: 1).also { s ->
                            done()
                            require(s.step >= 1 && s.min <= s.max && (s.max - s.min) % s.step == 0) { "$path.slots.$slot range" }
                        }
                    }
                }
            }
            require(slots.isNotEmpty()) { "$path needs slots" }
            val text = if (kind == Kind.WORD) str("text") else null
            Template(name, kind, slots, text, str("expression"), str("hint"), optInt("minAnswer") ?: 1, optInt("maxAnswer") ?: 99_999,
                optBool("mentalProducts") ?: false)
                .also { done() }
        }
    }
}

/** Strict JSON object reader: every key must be read, so a typo in the spec fails instead of being ignored. */
class Reader(private val o: JsonObject, val path: String) {
    private val used = mutableSetOf<String>()
    private fun get(key: String): JsonElement { used += key; return requireNotNull(o[key]) { "$path.$key is missing" } }
    fun has(key: String) = key in o
    fun str(key: String): String = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
        ?.also { require(it.isNotBlank()) { "$path.$key is blank" } } ?: bad("$path.$key must be text")
    fun int(key: String): Int = (get(key) as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull ?: bad("$path.$key must be an integer")
    fun long(key: String): Long = (get(key) as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull ?: bad("$path.$key must be an integer")
    fun obj(key: String): JsonObject = get(key) as? JsonObject ?: bad("$path.$key must be an object")
    fun arr(key: String): JsonArray = get(key) as? JsonArray ?: bad("$path.$key must be an array")
    fun optStr(key: String) = if (has(key)) str(key) else null
    fun optInt(key: String) = if (has(key)) int(key) else null
    fun optBool(key: String) = if (has(key)) (get(key) as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull ?: bad("$path.$key must be true or false") else null
    fun optObj(key: String) = if (has(key)) obj(key) else null
    fun done() { require(o.keys.all { it in used }) { "$path: unknown keys ${o.keys - used}" } }
}

private fun bad(message: String): Nothing = throw IllegalArgumentException(message)

/**
 * A product done in the head: with the trailing zeros taken off, both factors are single digits, as in the book's
 * 2 · 30, 500 · 6 and 50 · 20. 2 · 37 or 70 · 15 need column multiplication and are not mental.
 */
fun isMentalProduct(a: Int, b: Int): Boolean {
    fun strip(n: Int): Int { var x = n; while (x >= 10 && x % 10 == 0) x /= 10; return x }
    return strip(a) <= 9 && strip(b) <= 9
}
