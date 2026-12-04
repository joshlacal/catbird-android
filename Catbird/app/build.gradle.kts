/*
 * Copyright 2020 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

import java.util.Properties
import java.net.URI

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.parcelize)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.hilt)
    alias(libs.plugins.ksp)
    alias(libs.plugins.androidx.baselineprofile)
}

fun buildConfigString(value: String): String =
    "\"${value.replace("\\", "\\\\").replace("\"", "\\\"")}\""

fun localBuildSetting(
    name: String,
    providers: org.gradle.api.provider.ProviderFactory
): String =
    providers.gradleProperty(name).orNull
        ?: providers.environmentVariable(name).orNull
        ?: ""

// Instrumentation can select a disposable gateway and delivery home for a debug APK.
// Both origins must belong to the local fixture namespace. Release uses its compiled defaults.
val fixtureGateway = providers.gradleProperty("catbirdFixtureGateway").orNull
val fixtureDelivery = providers.gradleProperty("catbirdFixtureDelivery").orNull
val fixtureDeliveryDid = providers.gradleProperty("catbirdFixtureDeliveryDid").orNull
val fixtureRes = providers.gradleProperty("catbirdFixtureResources").orNull
if (listOf(fixtureGateway, fixtureDelivery, fixtureDeliveryDid, fixtureRes).any { it != null }) {
    for (origin in listOf(fixtureGateway, fixtureDelivery)) {
        val uri = URI(requireNotNull(origin))
        require(uri.scheme == "https" && uri.host?.endsWith(".request-fixture.catbird.blue") == true &&
            uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null &&
            uri.path.orEmpty().trim('/').isEmpty()) { "Invalid fixture origin" }
    }
    require(fixtureDeliveryDid?.startsWith("did:web:") == true && !fixtureRes.isNullOrBlank())
}

android {
    namespace = "blue.catbird"
    compileSdk = libs.versions.compileSdk.get().toInt()
    compileSdkMinor = libs.versions.compileSdkMinor.get().toInt()
    ndkVersion = libs.versions.ndk.get()
    defaultConfig {
        applicationId = "blue.catbird"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = 1
        versionName = "1.0.0"
        buildConfigField("String", "CATBIRD_GATEWAY_URL", "\"https://api.catbird.blue\"")
        buildConfigField("String", "CATBIRD_HOME_DS_URL", "\"https://chat.catbird.blue\"")
        buildConfigField("String", "CATBIRD_HOME_DS_DID", "\"did:web:chat.catbird.blue\"")
        buildConfigField("String", "CATBIRD_GATEWAY_URL_DEV", "\"https://api.catbird.blue\"")
        buildConfigField("String", "CATBIRD_OAUTH_CLIENT_ID", "\"https://catbird.blue/oauth-client-metadata.json\"")
        buildConfigField("String", "CATBIRD_OAUTH_CALLBACK_URL", "\"https://catbird.blue/oauth/callback\"")
        // Optional local Firebase configuration for FCM without checked-in google-services.json.
        // Provide via ~/.gradle/gradle.properties or environment variables if needed.
        buildConfigField(
            "String",
            "CATBIRD_FIREBASE_APPLICATION_ID",
            buildConfigString(localBuildSetting("CATBIRD_FIREBASE_APPLICATION_ID", providers))
        )
        buildConfigField(
            "String",
            "CATBIRD_FIREBASE_API_KEY",
            buildConfigString(localBuildSetting("CATBIRD_FIREBASE_API_KEY", providers))
        )
        buildConfigField(
            "String",
            "CATBIRD_FIREBASE_PROJECT_ID",
            buildConfigString(localBuildSetting("CATBIRD_FIREBASE_PROJECT_ID", providers))
        )
        buildConfigField(
            "String",
            "CATBIRD_FIREBASE_GCM_SENDER_ID",
            buildConfigString(localBuildSetting("CATBIRD_FIREBASE_GCM_SENDER_ID", providers))
        )
        buildConfigField(
            "String",
            "CATBIRD_FIREBASE_STORAGE_BUCKET",
            buildConfigString(localBuildSetting("CATBIRD_FIREBASE_STORAGE_BUCKET", providers))
        )

        testInstrumentationRunner = "blue.catbird.ProtocolFixtureTestRunner"

        vectorDrawables {
            useSupportLibrary = true
        }

    }

    signingConfigs {
        create("release") {
            // Real release signing comes from keystore.properties (gitignored)
            // or CATBIRD_RELEASE_* env vars. Falls back to the debug keystore
            // ONLY so local release builds compile — never ship that artifact.
            val props = Properties()
            val propsFile = rootProject.file("keystore.properties")
            if (propsFile.exists()) {
                propsFile.inputStream().use { props.load(it) }
            }
            val storePath = props.getProperty("storeFile")
                ?: System.getenv("CATBIRD_RELEASE_STORE_FILE")
            if (storePath != null) {
                storeFile = File(storePath)
                storePassword = props.getProperty("storePassword")
                    ?: System.getenv("CATBIRD_RELEASE_STORE_PASSWORD")
                keyAlias = props.getProperty("keyAlias")
                    ?: System.getenv("CATBIRD_RELEASE_KEY_ALIAS")
                keyPassword = props.getProperty("keyPassword")
                    ?: System.getenv("CATBIRD_RELEASE_KEY_PASSWORD")
            } else {
                logger.warn("Release signing: no keystore.properties or CATBIRD_RELEASE_* env — falling back to debug keystore (DO NOT SHIP)")
                val userKeystore = File(System.getProperty("user.home"), ".android/debug.keystore")
                if (userKeystore.exists()) {
                    storeFile = userKeystore
                    storePassword = "android"
                    keyAlias = "androiddebugkey"
                    keyPassword = "android"
                }
            }
        }
    }

    buildTypes {
        debug {
            ndk.abiFilters += "arm64-v8a"
            isDebuggable = true
            isMinifyEnabled = false
            applicationIdSuffix = ".debug"
            if (fixtureGateway != null) {
                buildConfigField("String", "CATBIRD_GATEWAY_URL", buildConfigString(fixtureGateway))
                buildConfigField("String", "CATBIRD_GATEWAY_URL_DEV", buildConfigString(fixtureGateway))
                buildConfigField("String", "CATBIRD_HOME_DS_URL", buildConfigString(requireNotNull(fixtureDelivery)))
                buildConfigField("String", "CATBIRD_HOME_DS_DID", buildConfigString(requireNotNull(fixtureDeliveryDid)))
            }
        }

        release {
            ndk.abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        // Enable desugaring for Java 8+ APIs on older Android versions
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    composeCompiler {
        stabilityConfigurationFiles.add(project.layout.projectDirectory.file("compose-stability.conf"))
        reportsDestination = layout.buildDirectory.dir("compose_compiler")
        metricsDestination = layout.buildDirectory.dir("compose_compiler")
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
            all {
                it.jvmArgs("-Xmx4096m", "-XX:+UseG1GC")
                // Robolectric 4.17 needs these JDK internals on Java 17+.
                // https://robolectric.org/getting-started/#running-with-java-17-and-higher
                it.jvmArgs(
                    "--add-opens=java.base/java.lang=ALL-UNNAMED",
                    "--add-opens=java.base/java.util=ALL-UNNAMED",
                    "--add-opens=java.base/java.io=ALL-UNNAMED",
                    "--add-opens=java.base/java.net=ALL-UNNAMED",
                    "--add-opens=java.base/java.security=ALL-UNNAMED",
                    "--add-opens=java.base/java.text=ALL-UNNAMED",
                    "--add-opens=java.base/jdk.internal.access=ALL-UNNAMED",
                    "--add-opens=java.desktop/java.awt.font=ALL-UNNAMED",
                    "--add-opens=jdk.compiler/com.sun.tools.javac.api=ALL-UNNAMED",
                )
                val isMacArm64 = System.getProperty("os.name").startsWith("Mac") &&
                    System.getProperty("os.arch") in setOf("aarch64", "arm64")
                // Isolate instrumented Robolectric/MockK classes and avoid the
                // observed optimizing-JIT stalls on macOS ARM64. Test-only.
                if (isMacArm64) {
                    it.jvmArgs("-XX:TieredStopAtLevel=1")
                }
                it.maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1)
                it.forkEvery = if (isMacArm64) 1 else 40
                it.systemProperty("robolectric.logging.enabled", "false")
                it.jvmArgumentProviders.add(
                    CommandLineArgumentProvider {
                        val explicitDylib = System.getenv("CATBIRD_MLS_HOST_DYLIB")
                            ?.takeIf { path -> path.isNotBlank() }
                            ?.let(::File)
                        val hostName = System.mapLibraryName("catbird_android_fixture")
                        val candidate = explicitDylib
                            ?: rootProject.file("mlsffi/build/host-jna/$hostName")
                        if (candidate.isFile) {
                            listOf(
                                "-Djna.library.path=${candidate.parentFile.absolutePath}",
                                "-Duniffi.component.catbird_mls.libraryOverride=${candidate.absolutePath}",
                                "-Duniffi.component.catbird_android_fixture.libraryOverride=${candidate.absolutePath}",
                            )
                        } else {
                            emptyList()
                        }
                    }
                )
                it.testLogging {
                    events("started", "passed", "skipped", "failed")
                    exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
                    showStandardStreams = false
                }
            }
        }
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/LICENSE*"
            excludes += "/META-INF/NOTICE*"
        }
        jniLibs {
            // regenerate.sh already strips these binaries and records their final byte digests.
            keepDebugSymbols += "**/libcatbird_mls.so"
            excludes += listOf(
                "lib/armeabi/*",
                "lib/mips/*",
                "lib/mips64/*"
            )
        }
    }

    // Pkl-generated Catbird brand token sources. pkl-codegen-kotlin emits
    // `<out>/kotlin/<package>/*.kt` + `<out>/resources/META-INF/...` (Maven
    // convention), so the output root is .../brand/main and srcDirs points
    // at .../brand/main/kotlin.
    sourceSets["test"].kotlin.srcDir("src/sharedTest/kotlin")
    sourceSets["androidTest"].kotlin.srcDir("src/sharedTest/kotlin")
    sourceSets["androidTest"].assets.srcDir(layout.buildDirectory.dir("generated/testPushAssets").get().asFile)
    sourceSets["androidTest"].jniLibs.srcDir(layout.buildDirectory.dir("generated/testProtocolJni").get().asFile)
    fixtureRes?.let { sourceSets["debug"].res.srcDir(it) }
    providers.gradleProperty("catbirdGolden50Dir").orNull?.let { corpus ->
        require(file(corpus).resolve("MANIFEST.sha256").isFile) { "Golden-50 manifest missing from $corpus" }
        sourceSets["androidTest"].assets.srcDir(corpus)
    }
    sourceSets["main"].kotlin.srcDirs(
        "build/generated/source/brand/main/kotlin"
    )
}

baselineProfile {
    automaticGenerationDuringBuild = false
    saveInSrc = true
    baselineProfileOutputDir = "src/main/baselineProfiles"
}

// Catbird design-system tokens.
//
// pkl-codegen-kotlin emits typed Kotlin data classes from docs/brand/
// tokens/*.pkl into build/generated/source/brand/main/kotlin/blue/catbird/
// brand/. `pkl eval` produces the JSON snapshot bundled as an asset so
// the app can load tokens at runtime without shipping the Pkl evaluator
// (which does not run on ART — see apple/pkl#229).
//
// We don't use the `org.pkl-lang` Gradle plugin because its code
// generator spec requires a Java `SourceSet` (from the Java plugin),
// which Android's AGP doesn't expose through the same API. Calling the
// CLIs directly via Exec tasks is the straightforward path.
//
// Post-processing adds @Serializable to the generated data classes
// (pkl-codegen-kotlin has no kotlinx-serialization emitter) and writes
// BrandConstants.kt — compile-time Color vals from tokens.json, used
// as AccentColor enum seeds.
// Resolve a CLI tool that may live outside the Gradle daemon's PATH
// (Android Studio's GUI environment commonly lacks ~/.local/bin, Homebrew
// dirs, etc). Checks PATH first, then well-known install locations; returns
// an absolute path if found, otherwise the bare name so the failure still
// surfaces at task execution with a clear error.
fun resolveCli(name: String): String {
    val envPath = System.getenv("PATH").orEmpty().split(File.pathSeparator)
    val home = System.getProperty("user.home")
    val extra = listOf(
        "$home/.local/bin",
        "/opt/homebrew/bin",
        "/usr/local/bin",
    )
    return (envPath + extra)
        .map { File(it, name) }
        .firstOrNull { it.canExecute() }
        ?.absolutePath
        ?: name
}

val pklCodegenKotlinBin = resolveCli("pkl-codegen-kotlin")
val pklBin = resolveCli("pkl")

val defaultTokensDir = file("${rootProject.projectDir}/../../docs/brand/tokens").let { canonical ->
    if (canonical.exists()) canonical else file("${rootProject.projectDir}/../../../../Catbird+Petrel/docs/brand/tokens")
}
val tokensDir = providers.gradleProperty("catbirdBrandTokensDir")
    .map { file(it) }
    .getOrElse(defaultTokensDir)
val brandOutputRoot = layout.buildDirectory.dir("generated/source/brand/main")
val brandAssetDir = layout.projectDirectory.dir("src/main/assets/brand")
val brandPkgDir = layout.buildDirectory.dir("generated/source/brand/main/kotlin/blue/catbird/brand")

val generateBrandKotlin = tasks.register<Exec>("generateBrandKotlin") {
    description = "pkl-codegen-kotlin → typed data classes under blue.catbird.brand"
    workingDir = rootProject.projectDir
    // pkl-codegen-kotlin emits <out>/kotlin/<pkg>/*.kt so we pass the
    // parent directory and let it create the kotlin/ subfolder.
    val outputRoot = brandOutputRoot.get().asFile
    doFirst {
        outputRoot.deleteRecursively()
        outputRoot.mkdirs()
    }
    commandLine(
        pklCodegenKotlinBin,
        "--working-dir", rootProject.projectDir.absolutePath,
        "--rename", "catbird=blue.catbird.brand",
        "-o", outputRoot.absolutePath,
        "${tokensDir}/Color.pkl",
        "${tokensDir}/Space.pkl",
        "${tokensDir}/Radius.pkl",
        "${tokensDir}/Type.pkl",
        "${tokensDir}/Motion.pkl",
        "${tokensDir}/Material.pkl",
    )
    inputs.dir(tokensDir)
    outputs.dir(outputRoot)
}

val generateBrandJson = tasks.register<Exec>("generateBrandJson") {
    description = "pkl eval Catbird.pkl → src/main/assets/brand/tokens.json"
    workingDir = rootProject.projectDir
    val outputFile = brandAssetDir.file("tokens.json").asFile
    doFirst { outputFile.parentFile.mkdirs() }
    commandLine(
        "sh", "-c",
        "'$pklBin' eval --format json '${tokensDir}/Catbird.pkl' > '${outputFile.absolutePath}'"
    )
    inputs.dir(tokensDir)
    outputs.file(outputFile)
}

val postProcessBrandTokens = tasks.register<Exec>("postProcessBrandTokens") {
    description = "Inject @Serializable + emit BrandConstants.kt"
    dependsOn(generateBrandKotlin, generateBrandJson)
    workingDir = rootProject.projectDir
    commandLine(
        "python3",
        "${rootProject.projectDir}/scripts/post-process-brand.py",
        brandPkgDir.get().asFile.absolutePath,
        brandAssetDir.file("tokens.json").asFile.absolutePath,
    )
    inputs.dir(brandOutputRoot)
    inputs.file(brandAssetDir.file("tokens.json"))
    outputs.dir(brandOutputRoot)
}

tasks.named("preBuild") {
    dependsOn(postProcessBrandTokens)
}

tasks.matching { it.name.startsWith("ksp") }.configureEach {
    dependsOn(postProcessBrandTokens)
}

dependencies {
    implementation(libs.okhttp)
    // Desugaring for Java 8+ APIs
    coreLibraryDesugaring(libs.core.jdk.desugaring)

    // Module dependencies
    implementation(project(":mlsffi"))
    implementation(project(":petrel-kotlin"))
    implementation(project(":petrel-catbird-kotlin"))
    // Petrel K-256 signing/keygen runs in libsecp256k1 via JNI; the SDK ships no Android natives
    // when consumed as a source subproject, so the app supplies them (missing => NativeSecp256k1UnavailableException).
    implementation(libs.secp256k1.kmp.jni.android)

    // Kotlin
    implementation(libs.kotlin.stdlib)

    // AndroidX Core
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)

    // Compose BOM
    val composeBom = platform(libs.androidx.compose.bom)
    implementation(composeBom)
    androidTestImplementation(composeBom)

    // Compose UI
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    // Compose Material3
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material3.adaptive)
    implementation(libs.androidx.compose.material3.adaptive.layout)
    implementation(libs.androidx.compose.material3.adaptive.navigation)
    implementation(libs.androidx.compose.material3.adaptive.navigationSuite)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.composables.icons.lucide.android) {
        exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib")
    }

    // Compose Foundation
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.runtime)

    // Activity & Lifecycle
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.lifecycle.process)

    // Navigation
    implementation(libs.androidx.navigation.compose)

    // Hilt (Dependency Injection)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.hilt.navigation.compose)

    // Room (Database)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    // WorkManager
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)

    // Ktor (HTTP Client - used by Petrel)
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.android)
    implementation(libs.ktor.client.cio)
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.client.logging)
    implementation(libs.ktor.client.websockets)
    implementation(libs.ktor.serialization.kotlinx.json)

    // Coroutines
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.kotlinx.coroutines.test)

    // Kotlinx Serialization
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.serialization.cbor)

    // SQLCipher (Encrypted Database for MLS)
    implementation(libs.sqlcipher.android)

    // Timber (Logging)
    implementation(libs.timber)

    // Coil (Image Loading)
    implementation(libs.coil.compose)
    implementation(libs.coil.gif)
    implementation(libs.coil.network.okhttp)
    implementation(libs.coil.network.cache.control)

    // Media3 (ExoPlayer for video playback)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.ui)
    implementation(libs.media3.session)
    implementation(libs.media3.transformer)
    implementation(libs.media3.effect)

    // Approved parity dependencies (Wave 1+)
    // Lightbox zoom (me.saket.telephoto)
    implementation(libs.telephoto.zoomable)
    implementation(libs.telephoto.subsampling)
    // Image crop
    implementation(libs.ucrop)
    // QR encode (starter packs, invite)
    implementation(libs.zxing.core)
    // Drag reorder (saved feeds, lists)
    implementation(libs.reorderable)
    // ML Kit translate + barcode (post translate, invite scanner)
    implementation(libs.mlkit.translate)
    implementation(libs.mlkit.barcode)
    implementation(libs.mlkit.language.id)
    // CameraX (invite QR scanner)
    implementation(libs.camerax.core)
    implementation(libs.camerax.camera2)
    implementation(libs.camerax.lifecycle)
    implementation(libs.camerax.view)
    // hCaptcha (signup) — JitPack submodule notation (not valid in version catalog)
    implementation("com.github.hCaptcha.hcaptcha-android-sdk:sdk:5.1.0")
    // hCaptcha still requests Jackson 2.13.5. Align its JSON runtime on the
    // maintained compatible 2.x line rather than retaining vulnerable transitives.
    implementation(platform("com.fasterxml.jackson:jackson-bom:2.22.4"))

    // Security
    implementation(libs.androidx.security.crypto)
    implementation(libs.androidx.biometric)

    // Browser (Chrome Custom Tabs for OAuth)
    implementation("androidx.browser:browser:1.10.0")

    // Firebase Cloud Messaging (configured manually; no Google Services plugin required)
    implementation(platform("com.google.firebase:firebase-bom:35.1.0"))
    implementation("com.google.firebase:firebase-messaging")

    // Google Fonts
    implementation("androidx.compose.ui:ui-text-google-fonts")

    // ProfileInstaller for ART Ahead-Of-Time profile installation
    implementation(libs.androidx.profileinstaller)
    baselineProfile(project(":baselineprofile"))

    // Testing
    // Standard JVM JNA JAR (includes darwin-aarch64 / linux-x86-64 libjnidispatch) so host-JVM
    // unit tests execute real UniFFI/JNA calls against host libcatbird_mls without MockK; APK
    // builds continue to package :mlsffi's Android-only jna@aar.
    testImplementation(libs.jna)
    testImplementation("com.fasterxml.jackson.core:jackson-databind")
    testImplementation(libs.mockk)
    testImplementation(libs.robolectric)
    testImplementation(libs.junit)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestCompileOnly("net.java.dev.jna:jna:${libs.versions.jna.get()}@aar")
    androidTestImplementation("com.google.crypto.tink:tink-android:1.8.0")
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.espresso.core)
    androidTestImplementation(libs.androidx.test.uiautomator)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.ktor.client.okhttp)
}

// Workaround for KSP with Hilt
// https://github.com/google/dagger/issues/3965
ksp {
    arg("dagger.hilt.internal.useAggregatingRootProcessor", "false")
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        optIn.addAll(
            "kotlin.RequiresOptIn",
            "kotlinx.coroutines.ExperimentalCoroutinesApi",
            "kotlinx.coroutines.FlowPreview",
        )
    }
}

fun registerProtocolFixtureTask(name: String, platform: String, destination: File, libraryName: String) =
    tasks.register<Exec>(name) {
        val sdk = file(System.getenv("CATBIRD_MLS_DIR") ?: rootProject.file("../../catbird-mls").absolutePath)
        val fixture = rootProject.file("mlsffi/test-fixture")
        inputs.files(fixture.resolve("Cargo.toml.in"), fixture.resolve("build.sh"), fixture.resolve("src/lib.rs"),
            sdk.resolve("Cargo.lock"), sdk.resolve("Cargo.toml"),
            rootProject.file("mlsffi/native-packaged-manifest.json"))
        inputs.dir(sdk.resolve("src"))
        outputs.file(destination.resolve(libraryName))
        environment("CATBIRD_MLS_DIR", sdk.absolutePath)
        commandLine("bash", fixture.resolve("build.sh").absolutePath, platform, destination.absolutePath)
        onlyIf {
            platform != "host" || System.getenv("CATBIRD_MLS_HOST_DYLIB")?.let { file(it).isFile } != true
        }
    }

val hostProtocolFixture = registerProtocolFixtureTask(
    "prepareHostCatbirdMlsDylib", "host", rootProject.file("mlsffi/build/host-jna"),
    System.mapLibraryName("catbird_android_fixture"),
)
val androidProtocolFixture = registerProtocolFixtureTask(
    "prepareAndroidProtocolFixture", "android",
    layout.buildDirectory.dir("generated/testProtocolJni/arm64-v8a").get().asFile, "libcatbird_android_fixture.so",
)

tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    dependsOn(hostProtocolFixture)
}
tasks.matching { it.name == "mergeDebugAndroidTestJniLibFolders" }.configureEach {
    dependsOn(androidProtocolFixture)
}


// The signed receipt uses trust material with a seven-day freshness limit.
// Export fresh synthetic enrollment state for each instrumentation build.
val exportSignedPushFixture by tasks.registering(Exec::class) {
    val sdk = file(System.getenv("CATBIRD_PUSH_FIXTURE_SDK")
        ?: System.getenv("CATBIRD_MLS_DIR") ?: rootProject.file("../../catbird-mls").absolutePath)
    val fixture = layout.buildDirectory.dir("generated/testPushAssets/signed-push").get().asFile
    workingDir(sdk)
    inputs.file(sdk.resolve("tests/client_live_chat_data_plane.rs"))
    outputs.dir(fixture)
    outputs.upToDateWhen { false }
    environment("CATBIRD_PUSH_FIXTURE_DIR", fixture.absolutePath)
    environment("CMAKE_POLICY_VERSION_MINIMUM", "3.5")
    doFirst {
        val producer = sdk.resolve("tests/client_live_chat_data_plane.rs")
        check(producer.readText().contains("fn export_apple_push_receipt_fixture()")) {
            "Set CATBIRD_PUSH_FIXTURE_SDK to a catbird-mls checkout containing the signed wake fixture producer (#58)."
        }
    }
    commandLine("cargo", "test", "--locked", "--test", "client_live_chat_data_plane",
        "export_apple_push_receipt_fixture", "--", "--exact", "--ignored")
    doLast {
        check(fixture.resolve("receiver.db").length() > 0 && fixture.resolve("wake.json").length() > 0)
    }
}
tasks.matching { it.name == "mergeDebugAndroidTestAssets" }.configureEach {
    dependsOn(exportSignedPushFixture)
}
