# Pack specs and the pack builder (#23)

A pack spec (`<name>-spec.json`) says what a chapter pack contains. The builder turns it into the bundled pack
`app/src/main/assets/packs/<id>.v1.json`. Every answer is computed by `mathgen` or the engine's expression
evaluator; nothing numeric is written by hand.

## Flow (one Claude Code session on the parent's machine)

1. Scans stay in the git-ignored `docs/resources/`. Render pages only to `/tmp/skillit-pack-build/`.
2. Read the pages: which families, number ranges and carry counts each lesson uses, and the word-problem themes.
3. Read the child's filled-in answers. Write the analysis **only** to the git-ignored
   `docs/resources/math-book/analysis-<chapter>.md`. The spec may weight weak families (more items),
   but holds no notes about the child.
4. Write the spec: units (lesson, pages, `minItems`), entries, and Finnish templates and hints. No verbatim book text.
5. `:mathgen:buildPack` builds, validates with `MathGen.parsePack` (+ prompt/expression number check) and writes the pack.
6. `:mathgen:previewPack -PpackAnalysis=<analysis.md>` writes `~/skillit-private/preview-ch2.html` (owner-only; refused inside the repository and its worktrees)
   (outside the repo: it shows the analysis). Publish it privately for the parent.
7. Finnish language pass: hints and explanations may be reworded freely; prompts may be reworded but every
   number must stay (the validator rejects changed numbers). Put prompt rewording into the spec templates
   and rebuild, so the pack stays reproducible.
8. Parent approves → commit spec + pack. `:mathgen:test` fails if the bundled pack differs from a fresh build.

All Gradle runs: `flock /home/japurane/repos/skillit/.git/gradle-build.lock ./gradlew --no-daemon --max-workers=2 …`.

## Spec format

```json
{
  "id": "math-ch2", "version": 1, "grade": 4, "chapter": 2, "title": "…", "seed": 20261122,
  "templates": { "<name>": { "kind": "word|steps", "slots": {…}, "text": "…{slot}…", "expression": "…",
                             "hint": "…", "minAnswer": 1, "maxAnswer": 99999, "mentalProducts": false } },
  "units": [ { "id": "l14", "title": "…", "lesson": 14, "pages": [56, 57], "minItems": 30,
               "items": [ {"family": "tables", "params": {"table": [4, 6, 7]}, "count": 12, "hint": "…"},
                          {"template": "money-left", "count": 3} ] } ]
}
```

- **Family entries** call `MathGen.generate`. A param given as an array cycles: item *i* uses value *i* mod size.
  `hint` (optional) replaces the generator's hint.
- **Slots** are `{"min", "max", "step"}` ranges or a derived expression such as `"{n} * {each}"`.
- **`word`** templates become `mathgen` `word` items (numeric answer; slots 1–999).
  **`steps`** templates become step-by-step items (`Laske vaiheittain: …`) checked by `Expression.steps()`.
- A draw is rejected and redrawn (bounded) when division is not exact, a step goes negative, the answer is outside
  `minAnswer..maxAnswer`, a product is not mental when `mentalProducts` is true (with trailing zeros removed,
  both factors are single digits: 2 · 30 and 50 · 20 pass, 2 · 37 does not), or the item duplicates another. Seeds are mixed from the spec seed, unit, entry, item
  and attempt, so the build is deterministic. Unknown keys fail.

The builder lives in `mathgen/src/test/kotlin/fi/skillit/mathgen/pack/` (developer tool, like `samplePack`):
it is not in the runtime jar or the APK.
