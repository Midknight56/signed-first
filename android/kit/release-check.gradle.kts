// Release check: after every release build, the APK must hold what the app reads at run time. Unit tests read shared/
// from disk and run unshrunk resources, so a file the build leaves out, or a string the resource shrinker removes,
// passes every test and fails on a phone.
//
// Apply it in the app module: apply(from = "../kit/release-check.gradle.kts")
// Run it alone: ./gradlew :app:releaseCheck (after :app:assembleRelease)
//
// 1. Every literal shared path in src/main (Shared.json("p"), Shared.text("p"), "shared/p") is in assets/shared/.
//    A path built at run time ("schemas/$file") needs its folder to hold at least one file.
// 2. When the code reads default_web_client_id (Link Google reads it by name), the resource table still has it.

val releaseCheck = tasks.register("releaseCheck") {
    group = "verification"
    description = "Checks the release APK holds every shared file the app reads and the Google sign in client id."
    doLast {
        val apkDir = layout.buildDirectory.dir("outputs/apk/release").get().asFile
        val apk = apkDir.listFiles { f -> f.name.endsWith(".apk") }?.maxByOrNull { it.lastModified() }
            ?: throw GradleException("releaseCheck: no release APK in $apkDir. Run assembleRelease first.")
        val code = fileTree("src/main") { include("**/*.kt") }.files.joinToString("\n") { it.readText() }
        val literal = mutableSetOf<String>()
        val built = mutableSetOf<String>()
        Regex("""Shared\.\w+\("([^"]+)"""").findAll(code).forEach { m ->
            val p = m.groupValues[1]
            if ('$' in p) built += p.substringBefore('$') else literal += p
        }
        Regex(""""shared/([^"$]+)"""").findAll(code).forEach { literal += it.groupValues[1] }
        val names = java.util.zip.ZipFile(apk).use { z -> z.entries().asSequence().map { it.name }.toSet() }
        val problems = mutableListOf<String>()
        literal.sorted().filter { "assets/shared/$it" !in names }.forEach { problems += "missing asset: shared/$it" }
        built.sorted().filter { d -> names.none { it.startsWith("assets/shared/$d") } }.forEach { problems += "empty asset folder: shared/$it" }
        if ("default_web_client_id" in code) {
            val table = java.util.zip.ZipFile(apk).use { z -> z.getInputStream(z.getEntry("resources.arsc")).readBytes() }
            val name = "default_web_client_id"
            val found = String(table, Charsets.ISO_8859_1).contains(name) || String(table, Charsets.UTF_16LE).contains(name)
            if (!found) problems += "resource removed: string/default_web_client_id (keep it in res/raw/keep.xml)"
        }
        if (problems.isNotEmpty()) {
            throw GradleException("releaseCheck FAIL in ${apk.name}:\n" + problems.joinToString("\n") { "  $it" })
        }
        println("releaseCheck PASS: ${literal.size} literal shared paths, ${built.size} built paths checked in ${apk.name}")
    }
}

tasks.matching { it.name == "assembleRelease" }.configureEach { finalizedBy(releaseCheck) }
