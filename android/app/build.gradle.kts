import java.net.URI
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jlleitschuh.gradle.ktlint")
}

// Base URLs per build type. Nothing is hardcoded in source; BuildConfig.API_BASE_URL is the only entry point.
val debugBaseUrl: String = providers.gradleProperty("fastshareLocalUrl")
    .orElse("http://127.0.0.1:8000/")
    .get()
val releaseBaseUrl: String = providers.gradleProperty("fastshareProdUrl")
    .orElse(providers.environmentVariable("FASTSHARE_PROD_URL"))
    .orElse("https://fastshare.invalid/")
    .get()
require(releaseBaseUrl.startsWith("https://")) {
    "Release base URL must use https, got: $releaseBaseUrl"
}
require(debugBaseUrl.endsWith("/") && releaseBaseUrl.endsWith("/")) {
    "Base URLs must end with '/'"
}

// Release version: CI passes -PfastshareVersionCode and -PfastshareVersionName; local builds use the defaults.
val appVersionCode: Int = providers.gradleProperty("fastshareVersionCode").orElse("1").get().let { raw ->
    requireNotNull(raw.toIntOrNull()?.takeIf { it > 0 }) { "fastshareVersionCode must be a positive integer, got: $raw" }
}
val appVersionName: String = providers.gradleProperty("fastshareVersionName").orElse("0.1.0").get()
require(Regex("""^\d+\.\d+\.\d+$""").matches(appVersionName)) {
    "fastshareVersionName must look like 1.2.3, got: $appVersionName"
}

// Published releases must never point at the placeholder host.
val requireProdUrl: Boolean = providers.gradleProperty("fastshareRequireProdUrl").orElse("false").get().toBoolean()
require(!requireProdUrl || !releaseBaseUrl.contains(".invalid")) {
    "fastshareRequireProdUrl=true but the release base URL is $releaseBaseUrl. Set the repository variable FASTSHARE_PROD_URL " +
        "(or -PfastshareProdUrl) to the https API base URL ending with '/'."
}

android {
    namespace = "com.fastshare.app"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "com.fastshare.app"
        minSdk = 26
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersionName

        // MediaPipe ships ~70 MB of native code for 4 ABIs; x86/x86_64 are emulator-only, so keep real-phone ABIs.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        vectorDrawables {
            useSupportLibrary = true
        }
    }

    // Release signing only when all four env vars are set (CI release job, or a local signed build).
    // Values are never logged. Without them the release APK stays unsigned so local builds still pass.
    val keystorePathEnv = providers.environmentVariable("FASTSHARE_KEYSTORE_PATH").orNull
    val keystorePasswordEnv = providers.environmentVariable("FASTSHARE_KEYSTORE_PASSWORD").orNull
    val keyAliasEnv = providers.environmentVariable("FASTSHARE_KEY_ALIAS").orNull
    val keyPasswordEnv = providers.environmentVariable("FASTSHARE_KEY_PASSWORD").orNull
    val signingRequested = listOf(keystorePathEnv, keystorePasswordEnv, keyAliasEnv, keyPasswordEnv).all { !it.isNullOrBlank() }
    if (signingRequested && !file(keystorePathEnv!!).isFile) {
        throw GradleException("FASTSHARE_KEYSTORE_PATH is set but the keystore file does not exist")
    }
    signingConfigs {
        if (signingRequested) {
            create("release") {
                storeFile = file(keystorePathEnv!!)
                storePassword = keystorePasswordEnv
                keyAlias = keyAliasEnv
                keyPassword = keyPasswordEnv
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            if (signingRequested) signingConfig = signingConfigs.getByName("release")
            buildConfigField("String", "API_BASE_URL", "\"$releaseBaseUrl\"")
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            buildConfigField("String", "API_BASE_URL", "\"$debugBaseUrl\"")
            isMinifyEnabled = false
            applicationIdSuffix = ".debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    packaging {
        // Compress native libs inside the APK (smaller download).
        jniLibs { useLegacyPackaging = true }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    // Compose BOM
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    // Lifecycle + ViewModel
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")

    // Navigation
    implementation("androidx.navigation:navigation-compose:2.8.5")

    // CameraX
    val cameraxVersion = "1.4.1"
    implementation("androidx.camera:camera-core:$cameraxVersion")
    implementation("androidx.camera:camera-camera2:$cameraxVersion")
    implementation("androidx.camera:camera-lifecycle:$cameraxVersion")
    implementation("androidx.camera:camera-view:$cameraxVersion")

    // MediaPipe Hand Landmarker. 1.2.3 is the newest release with minSdk 24 (1.3.0 needs 28).
    // litertlm-android (LLM runtime, arm64/x86_64 only, ~48 MB native) is not used by
    // HandLandmarker; only ImageEmbedder and InteractiveSegmenter reference it.
    implementation("com.google.mediapipe:tasks-vision:1.2.3") {
        exclude(group = "com.google.ai.edge.litertlm", module = "litertlm-android")
    }

    // Networking
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:logging-interceptor:4.12.0")
    // Networking (Retrofit + Moshi)
    implementation("com.squareup.retrofit2:retrofit:2.11.0")
    implementation("com.squareup.retrofit2:converter-moshi:2.11.0")
    implementation("com.squareup.moshi:moshi-kotlin:1.15.1")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Image loading
    implementation("io.coil-kt:coil-compose:2.6.0")

    // Preload encryption: HPKE key wrapping for one receiver (Apache-2.0).
    implementation("com.google.crypto.tink:tink-android:1.24.0")
    // Preview orientation (EXIF read only; the preview itself is written without EXIF).
    implementation("androidx.exifinterface:exifinterface:1.3.7")

    // Testing
    testImplementation("junit:junit:4.13.2")
    testImplementation(composeBom)
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("androidx.test:core:1.7.0")
    testImplementation("androidx.test.ext:junit:1.3.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("io.mockk:mockk:1.13.13")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    // Test-only: builds throwaway LAN certificates for the pinned TLS tests (no key material is committed).
    testImplementation("org.bouncycastle:bcpkix-jdk18on:1.78.1")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

// Contract tests parse the backend's canonical responses.
tasks.withType<Test>().configureEach {
    systemProperty("fastshare.contractDir", rootProject.file("../shared/contract").absolutePath)
}

// MediaPipe hand landmarker model: downloaded from Google's official bucket, pinned by
// SHA-256 and cached in the Gradle user home. It is never committed to the repository.
abstract class DownloadHandModel : DefaultTask() {
    @get:Input abstract val url: Property<String>

    @get:Input abstract val sha256: Property<String>

    @get:Internal abstract val cacheDir: DirectoryProperty

    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    private fun digest(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { s ->
            val buf = ByteArray(65536)
            while (true) {
                val n = s.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { b -> "%02x".format(b) }
    }

    @TaskAction
    fun run() {
        val expected = sha256.get()
        val cached = cacheDir.get().asFile.resolve("hand_landmarker-$expected.task")
        if (!cached.exists() || digest(cached) != expected) {
            cached.parentFile.mkdirs()
            val part = File(cached.path + ".part")
            val src = url.get()
            try {
                val conn = URI(src).toURL().openConnection()
                conn.connectTimeout = 30_000
                conn.readTimeout = 60_000
                conn.getInputStream().use { input -> part.outputStream().use { output -> input.copyTo(output) } }
            } catch (e: java.io.IOException) {
                part.delete()
                throw GradleException(
                    "Failed to download hand_landmarker.task from $src (expected SHA-256 $expected): ${e.message}",
                    e
                )
            }
            val actual = digest(part)
            if (actual != expected) {
                part.delete()
                throw GradleException("hand_landmarker.task SHA-256 mismatch: expected $expected, got $actual")
            }
            if (!part.renameTo(cached)) throw GradleException("could not move model into cache")
        }
        val out = outputDir.get().asFile
        out.mkdirs()
        cached.copyTo(out.resolve("hand_landmarker.task"), overwrite = true)
    }
}

val downloadHandModel = tasks.register<DownloadHandModel>("downloadHandModel") {
    description = "Downloads hand_landmarker.task and verifies its pinned SHA-256."
    url.set("https://storage.googleapis.com/mediapipe-models/hand_landmarker/hand_landmarker/float16/1/hand_landmarker.task")
    sha256.set("fbc2a30080c3c557093b5ddfc334698132eb341044ccee322ccf8bcf3607cde1")
    cacheDir.set(File(gradle.gradleUserHomeDir, "caches/fastshare"))
    outputDir.set(layout.buildDirectory.dir("generated/handModel"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(downloadHandModel, DownloadHandModel::outputDir)
    }
}

ktlint {
    version.set("1.3.1")
    android.set(true)
    filter {
        exclude { it.file.path.contains("/build/") }
        include("**/src/**/*.kt")
    }
}
