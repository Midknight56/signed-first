import java.io.File

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

// After every release build: the APK holds every shared file the app reads, and the Google sign in client id.
apply(from = "../kit/release-check.gradle.kts")

// The Firebase config file is never committed. It is copied in from the private configs folder when present.
val firebaseConfig = file("google-services.json")
val privateConfig = File(
    (findProperty("signedfirst.configs") as String?) ?: "${rootDir}/../../hybrid-kit/configs/signed-first",
    "google-services.json",
)
// Copied on every build when it differs, so a stale copy (one without the Google sign in client) never ships.
if (privateConfig.exists() && (!firebaseConfig.exists() || !firebaseConfig.readBytes().contentEquals(privateConfig.readBytes()))) {
    privateConfig.copyTo(firebaseConfig, overwrite = true)
}
if (firebaseConfig.exists()) apply(plugin = "com.google.gms.google-services")

// shared/ (rules, schemas, prompts, strings, fonts, fixtures) is the one source for all three platforms.
val sharedDir = file("${rootDir}/../shared")
val sharedAssets = layout.buildDirectory.dir("generated/sharedAssets")
val syncShared by tasks.registering(Sync::class) {
    from(sharedDir) {
        exclude("fixtures/**", "logic/**")
    }
    // Two fixtures are product data the app reads at run time (web bundles both): the ready workspace and the
    // starter price book. Every other fixture is test data and stays out of the APK.
    from(sharedDir) {
        include("fixtures/workspace.w1.json", "fixtures/starter-book.json")
    }
    into(sharedAssets.map { it.dir("shared") })
}

android {
    namespace = "com.midknightltd.signedfirst"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.midknightltd.signedfirst"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // The release key lives outside git; the Gradle property signedfirst.signing names its note file (set it in the
    // Gradle user properties or with -P). With no note file, a release build is made unsigned, so a fresh clone builds.
    val signingNote = (findProperty("signedfirst.signing") as String?)?.let { file(it) }
    val signingValues = if (signingNote?.exists() == true) signingNote.readLines().filter { "=" in it && !it.startsWith("#") }
        .associate { it.substringBefore("=").trim() to it.substringAfter("=").trim() } else emptyMap()
    if (signingValues.isNotEmpty()) {
        signingConfigs {
            create("release") {
                storeFile = file(signingValues.getValue("KEYSTORE_PATH"))
                storePassword = signingValues.getValue("KEYSTORE_PASSWORD")
                keyAlias = signingValues.getValue("KEY_ALIAS")
                keyPassword = signingValues.getValue("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            if (signingValues.isNotEmpty()) signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    sourceSets {
        getByName("main").assets.srcDir(sharedAssets.get().asFile)
        // The device tests read the shared fixtures (hash.cases.json, workspace.w1.json) from the test app's own assets,
        // by bare name, in every build; before, only a -Pproof build packed them (a plain debug run failed with FileNotFoundException).
        getByName("androidTest").assets.srcDir("${rootDir}/../shared/fixtures")
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.systemProperty("kit.fixtures", "${rootDir}/../shared/fixtures")
            it.systemProperty("shared.dir", "${rootDir}/../shared")
            it.systemProperty("captures.dir", "${rootDir}/build/captures")
            it.maxHeapSize = "2g"
        }
    }

    packaging {
        resources.excludes += setOf("META-INF/{AL2.0,LGPL2.1}", "META-INF/LICENSE*")
    }
}

kotlin {
    jvmToolchain(17)
    compilerOptions {
        optIn.add("com.google.firebase.ai.type.PublicPreviewAPI")
        optIn.add("androidx.compose.material3.ExperimentalMaterial3Api")
    }
}

tasks.named("preBuild") { dependsOn(syncShared) }

// The app's version stays under 1.0 until he approves 1.0 (docs/VERSION-1.0-APPROVED.md must hold his words).
val versionGate by tasks.registering {
    doLast {
        val name = android.defaultConfig.versionName ?: "0"
        val major = name.substringBefore('.').toIntOrNull() ?: 0
        if (major >= 1 && !file("${rootDir}/../docs/VERSION-1.0-APPROVED.md").exists()) {
            throw GradleException("version $name is 1.0 or more without docs/VERSION-1.0-APPROVED.md")
        }
    }
}
tasks.named("preBuild") { dependsOn(versionGate) }

// A device test or install with no ANDROID_SERIAL goes to every phone adb sees, a personal phone too, and a device
// test uninstalls the app there after. So these tasks stop before any work unless ANDROID_SERIAL names one device.
gradle.taskGraph.whenReady {
    val toDevice = allTasks.filter { it.project == project && Regex("^(connected\\w*AndroidTest|install\\w+|uninstall\\w+)$").matches(it.name) }
    if (toDevice.isNotEmpty() && System.getenv("ANDROID_SERIAL").isNullOrBlank()) {
        throw GradleException(
            "${toDevice.first().name} needs ANDROID_SERIAL set to one device (for example emulator-5554), " +
                "or it reaches every phone adb sees.",
        )
    }
}

// A device test run that ran no test fails. The test engine starts its own adb with the default server port (5037):
// it does not pass on ANDROID_ADB_SERVER_PORT, so with the device on another adb server it found no device, ran 0
// tests and still ended in BUILD SUCCESSFUL.
/** Reports written since [since] under [dir], and the tests they ran (the tests="N" of each report's first suite tag). */
fun connectedTestCount(dir: File, since: Long): Pair<Int, Int> {
    val reports = dir.walkTopDown()
        .filter { it.isFile && it.name.startsWith("TEST-") && it.name.endsWith(".xml") && it.lastModified() >= since }
        .toList()
    return reports.size to reports.sumOf { Regex("<testsuites?\\b[^>]*\\btests=\"(\\d+)\"").find(it.readText())?.groupValues?.get(1)?.toInt() ?: 0 }
}
val connectedResults = layout.buildDirectory.dir("outputs/androidTest-results/connected").get().asFile
tasks.matching { Regex("^connected\\w*AndroidTest$").matches(it.name) }.configureEach {
    var started = 0L
    doFirst { started = System.currentTimeMillis() }
    doLast {
        val (reports, ran) = connectedTestCount(connectedResults, started - 2000)
        if (ran == 0) {
            val port = System.getenv("ANDROID_ADB_SERVER_PORT")
            throw GradleException(
                "$name ran 0 tests on ${System.getenv("ANDROID_SERIAL")} ($reports reports). The test engine asks the adb " +
                    "server on port 5037" + (if (!port.isNullOrBlank() && port != "5037") ", not ANDROID_ADB_SERVER_PORT=$port" else "") +
                    ": the device must be listed by `adb -P 5037 devices`, or run the test APK with `adb -P ${port ?: "5037"} shell am instrument`.",
            )
        }
    }
}

dependencies {
    implementation(project(":kit"))
    ksp("com.google.firebase:firebase-ai-ksp-processor:17.0.0")

    val composeBom = platform("androidx.compose:compose-bom:2026.09.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.navigation:navigation-compose:2.10.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    testImplementation("org.jetbrains.kotlin:kotlin-test-junit:2.4.21")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18")
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("androidx.test.ext:junit:1.3.0")

    androidTestImplementation(composeBom)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
}

// Batch proof build (-Pproof only): kit proof.gradle.
apply(from = "../kit/proof.gradle")
