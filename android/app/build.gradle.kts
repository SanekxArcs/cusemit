import java.net.URI
import java.security.MessageDigest
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// ── sherpa-onnx (local wake-word runtime) ────────────────────────────────────
// Same upstream release as the web app's WASM runtime (public/voice/sherpa/
// NOTICE.md). The AAR is 49 MB, so it is fetched once and checked against a
// pinned hash instead of living in git.
val sherpaVersion = "2.0.1"
val sherpaSha256 = "a8d09d1d32f3eb8520482c6d3d43fae674681c5b050385967c70a3c2c9bf0ee7"
val sherpaAar = layout.projectDirectory.file("libs/sherpa-onnx-$sherpaVersion.aar").asFile

fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(1 shl 16)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

if (!sherpaAar.exists()) {
    logger.lifecycle("Downloading sherpa-onnx $sherpaVersion (49 MB, first build only)…")
    sherpaAar.parentFile.mkdirs()
    val partial = File(sherpaAar.path + ".part")
    URI("https://github.com/k2-fsa/sherpa-onnx/releases/download/v$sherpaVersion/sherpa-onnx-$sherpaVersion.aar")
        .toURL().openStream().use { input -> partial.outputStream().use { input.copyTo(it) } }
    check(sha256(partial) == sherpaSha256) {
        partial.delete()
        "sherpa-onnx download did not match the pinned SHA-256."
    }
    partial.renameTo(sherpaAar)
}

// ── Sync backend ─────────────────────────────────────────────────────────────
// Reuses the web app's Convex deployment: -PconvexUrl=… wins, otherwise the
// VITE_CONVEX_URL the web build already reads. Without one, sync is disabled.
fun convexUrl(): String {
    providers.gradleProperty("convexUrl").orNull?.let { return it.trim() }
    for (name in listOf(".env.local", ".env")) {
        val file = rootProject.file("../$name")
        if (!file.isFile) continue
        file.readLines()
            .lastOrNull { it.trim().startsWith("VITE_CONVEX_URL=") }
            ?.substringAfter("=")?.substringBefore("#")?.trim()?.trim('"', '\'')
            ?.takeIf { it.startsWith("https://") && "your-deployment" !in it }
            ?.let { return it }
    }
    return ""
}

// The keyword-spotting model is shared with the web app rather than duplicated.
val kwsAssets = layout.buildDirectory.dir("generated/kwsAssets")
val copyKwsModels = tasks.register<Copy>("copyKwsModels") {
    from(rootProject.file("../public/voice/sherpa")) {
        include("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt")
    }
    into(kwsAssets.map { it.dir("kws") })
}

// ── Release signing and version ──────────────────────────────────────────────
// The release key comes from android/keystore.properties on this computer, or
// from SIGNING_* environment variables on GitHub Actions. Without either, the
// release build falls back to the debug key so the project still builds.
val keystoreProps = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}
fun signingValue(name: String): String? =
    (keystoreProps.getProperty(name) ?: System.getenv("SIGNING_" + name.uppercase()))?.takeIf { it.isNotBlank() }

val releaseStoreFile = signingValue("storeFile")

// On GitHub Actions a tag like android-v1.2.3 sets the version: versionName
// 1.2.3 and versionCode 10203. Android only installs an update with a higher
// versionCode, so the in-app updater depends on this. The repository also
// holds the web app, hence the "android-" prefix. Local builds use the defaults.
val tagVersion = System.getenv("GITHUB_REF_NAME")
    ?.let { Regex("""^android-v(\d+)\.(\d+)\.(\d+)$""").matchEntire(it) }
    ?.destructured?.let { (major, minor, patch) -> Triple(major.toInt(), minor.toInt(), patch.toInt()) }

android {
    namespace = "dev.od.cusemit"
    compileSdk = 37

    defaultConfig {
        applicationId = "dev.od.cusemit"
        minSdk = 26
        targetSdk = 36
        versionCode = tagVersion?.let { (major, minor, patch) -> major * 10000 + minor * 100 + patch } ?: 10500
        versionName = tagVersion?.let { (major, minor, patch) -> "$major.$minor.$patch" } ?: "1.5.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "CONVEX_URL", "\"${convexUrl()}\"")
        ndk {
            // 32-bit x86 only ever ran on long-retired emulators.
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }

    signingConfigs {
        if (releaseStoreFile != null) {
            create("release") {
                storeFile = rootProject.file(releaseStoreFile)
                storePassword = signingValue("storePassword")
                keyAlias = signingValue("keyAlias")
                keyPassword = signingValue("keyPassword") ?: signingValue("storePassword")
                storeType = "pkcs12"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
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
    androidResources {
        noCompress += "onnx"
    }
    sourceSets["main"].assets.srcDir(kwsAssets.get().asFile)
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

tasks.named("preBuild") { dependsOn(copyKwsModels) }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    // Baby monitor: camera pictures from a service.
    implementation("androidx.camera:camera-camera2:1.5.1")
    implementation("androidx.camera:camera-lifecycle:1.5.1")
    implementation(files(sherpaAar))
    // The light offline speech model only comes as a .tar.bz2.
    implementation("org.apache.commons:commons-compress:1.28.0")

    testImplementation("junit:junit:4.13.2")

    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
}
