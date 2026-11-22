package fi.skillit.mathgen.pack

import java.io.File

/**
 * Developer entry point for the Gradle tasks (test sources only: not in the runtime jar or the APK).
 *   build   <spec.json> <pack.json>                       builds, validates and writes the bundled pack
 *   preview <spec.json> <pack.json> <analysis.md|-> <out.html>   checks the bundled pack equals a fresh build,
 *           then writes the HTML preview (outside the repo: it contains the private analysis)
 */
fun main(args: Array<String>) {
    val spec = PackSpec.parse(File(args.getOrElse(1) { usage() }).readText())
    when (args[0]) {
        "build" -> {
            require(args.size == 3) { usage() }
            val built = PackBuilder.build(spec)
            File(args[2]).apply { parentFile.mkdirs() }.writeText(built.json)
            println("Wrote ${args[2]}: " + built.pack.units.joinToString { "${it.id} ${it.exercises.size}" } +
                " (${built.items.size} items, validated with MathGen.parsePack)")
        }
        "preview" -> {
            require(args.size == 5) { usage() }
            val built = PackBuilder.build(spec)
            val bundled = File(args[2]).takeIf { it.exists() }?.readText()
            require(bundled == built.json) { "${args[2]} is missing or out of date: run :mathgen:buildPack first" }
            PackBuilder.validate(bundled)
            val analysis = args[3].takeIf { it != "-" }?.let(::File)?.takeIf { it.exists() }?.readText()
            if (analysis == null) println("No analysis file: the preview has no weak-spot summary")
            val out = File(args[4]).canonicalFile
            System.getProperty("skillit.root")?.let { root ->
                require(!out.startsWith(File(root).canonicalFile)) { "Write the preview outside the repository: it contains private analysis" }
            }
            out.parentFile.mkdirs()
            out.writeText(PackPreview.render(built, analysis))
            println("Wrote $out (${built.items.size} items)")
        }
        else -> usage()
    }
}

private fun usage(): Nothing = throw IllegalArgumentException(
    "usage: build <spec> <pack> | preview <spec> <pack> <analysis.md|-> <out.html>")
