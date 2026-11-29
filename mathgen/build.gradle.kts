plugins { alias(libs.plugins.kotlin.jvm) }
kotlin { jvmToolchain(21) }
dependencies {
    api(project(":engine"))
    testImplementation(libs.junit)
    testImplementation(libs.json.schema.validator)
}
tasks.test {
    val sample = rootProject.file("content-schema/examples/mathgen-sample.v1.json")
    inputs.file(sample)
    systemProperty("mathgenSample", sample.absolutePath)
}
tasks.register<JavaExec>("samplePack") {
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("fi.skillit.mathgen.SamplePackKt")
    args(rootProject.file("content-schema/examples/mathgen-sample.v1.json").absolutePath)
}

// #23 pack builder (test sources: never in the runtime jar or APK). See content-schema/packs/README.md.
val packSpec = rootProject.file("content-schema/packs/ch2-spec.json")
val bundledPack = rootProject.file("app/src/main/assets/packs/math-ch2.v1.json")
tasks.test {
    inputs.file(packSpec)
    inputs.file(bundledPack).optional()
    systemProperty("packSpec", packSpec.absolutePath)
    systemProperty("bundledPack", bundledPack.absolutePath)
}
tasks.register<JavaExec>("buildPack") {
    description = "Builds and validates app/src/main/assets/packs/math-ch2.v1.json from the chapter 2 spec"
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("fi.skillit.mathgen.pack.PackBuilderMainKt")
    args("build", packSpec.absolutePath, bundledPack.absolutePath)
}
tasks.register<JavaExec>("previewPack") {
    description = "Writes the private HTML preview (-PpackAnalysis=<analysis.md>, -PpreviewOut=<file outside the repo>)"
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("fi.skillit.mathgen.pack.PackBuilderMainKt")
    systemProperty("skillit.root", rootProject.rootDir.absolutePath)
    args("preview", packSpec.absolutePath, bundledPack.absolutePath,
        providers.gradleProperty("packAnalysis").getOrElse("-"),
        providers.gradleProperty("previewOut").getOrElse(System.getProperty("user.home") + "/skillit-private/preview-ch2.html"))
}
