// The hybrid kit for Android. This folder is copied as is into each app repo at android/kit/.
// Dependency versions read on 17 Nov 2026:
//   firebase-ai 18.2.0, firebase-ai-ondevice 16.0.0-beta08, firebase-appcheck-debug 20.1.0
//     https://firebase.google.com/docs/ai-logic/hybrid/android/get-started
//   Firebase BoM 35.2.0, firebase-appcheck-playintegrity 20.1.0 (dl.google.com maven-metadata.xml)
plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "com.midknightltd.hybridkit"
    compileSdk = 36
    defaultConfig {
        // firebase-ai-ondevice "requires ... at minimum API level 26" (get started page).
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
        val fixtures = (project.findProperty("kit.fixtures") as? String)?.let(rootProject::file)
            ?: rootProject.file("../shared/fixtures").takeIf { it.isDirectory }
            ?: rootProject.file("../shell/shared/fixtures")
        unitTests.all {
            it.systemProperty("kit.fixtures", fixtures.absolutePath)
            it.inputs.file(fixtures.resolve("logic/personal_scan.json"))
        }
    }
}

kotlin {
    jvmToolchain(17)
    compilerOptions {
        optIn.add("com.google.firebase.ai.type.PublicPreviewAPI")
    }
}

dependencies {
    api(platform("com.google.firebase:firebase-bom:35.2.0"))
    api("com.google.firebase:firebase-ai:18.2.0")
    api("com.google.firebase:firebase-ai-ondevice:16.0.0-beta08")
    api("com.google.firebase:firebase-auth")
    api("com.google.firebase:firebase-firestore")
    api("com.google.firebase:firebase-config")
    api("com.google.firebase:firebase-appcheck")
    // ML Kit genai-prompt 1.0.0-beta5 loads com.google.gson.internal.bind.JavaTimeTypeAdapters by name from its own
    // copy of Gson. Gson 2.14.0 has that class, R8 opens its constructor in release builds, and the cast then throws on
    // every typed read on the phone model. 2.13.2 has no such class, so the load fails safely. gRPC (Firestore) asks
    // for 2.14.0 and uses only Gson's JSON reader.
    constraints {
        api("com.google.code.gson:gson") {
            version { strictly("2.13.2") }
            because("2.14.0 breaks typed reads on the phone model in release builds")
        }
    }
    implementation("com.google.firebase:firebase-appcheck-debug:20.1.0")
    implementation("com.google.firebase:firebase-appcheck-playintegrity:20.1.0")
    // Link Google: Credential Manager 1.6.0 and googleid 1.2.1, the newest stable in dl.google.com maven-metadata.xml (17 Nov 2026).
    implementation("androidx.credentials:credentials:1.6.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.6.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.2.1")
    api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    api("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    api("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.11.0")

    testImplementation("org.jetbrains.kotlin:kotlin-test-junit:2.4.21")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    testImplementation("junit:junit:4.13.2")
}
