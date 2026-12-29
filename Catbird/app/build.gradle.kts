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

import java.io.ByteArrayOutputStream
import java.net.URI
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.parcelize)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.hilt)
    alias(libs.plugins.ksp)
    alias(libs.plugins.androidx.baselineprofile)
    alias(libs.plugins.ktlint)
    alias(libs.plugins.detekt)
}

fun buildConfigString(value: String): String = "\"${value.replace("\\", "\\\\").replace("\"", "\\\"")}\""

fun localBuildSetting(
    name: String,
    providers: org.gradle.api.provider.ProviderFactory,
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
        require(
            uri.scheme == "https" &&
                uri.host?.endsWith(".request-fixture.catbird.blue") == true &&
                uri.rawUserInfo == null &&
                uri.rawQuery == null &&
                uri.rawFragment == null &&
                uri.path
                    .orEmpty()
                    .trim('/')
                    .isEmpty(),
        ) { "Invalid fixture origin" }
    }
    require(fixtureDeliveryDid?.startsWith("did:web:") == true && !fixtureRes.isNullOrBlank())
}

data class ReleaseSigningResolution(
    val storeFile: File? = null,
    val storePassword: String? = null,
    val keyAlias: String? = null,
    val keyPassword: String? = null,
    val usingLocalDebugFallback: Boolean = false,
    val validationError: String? = null,
)

fun resolveReleaseSigning(): ReleaseSigningResolution {
    val props = Properties()
    val propsFile = rootProject.file("keystore.properties")
    if (propsFile.isFile) {
        propsFile.inputStream().use { props.load(it) }
    }

    fun readSigningField(
        propKey: String,
        envKey: String,
    ): String? =
        props.getProperty(propKey)?.trim()?.takeIf { it.isNotEmpty() }
            ?: System.getenv(envKey)?.trim()?.takeIf { it.isNotEmpty() }

    val storePath = readSigningField("storeFile", "CATBIRD_RELEASE_STORE_FILE")
    val storePass = readSigningField("storePassword", "CATBIRD_RELEASE_STORE_PASSWORD")
    val alias = readSigningField("keyAlias", "CATBIRD_RELEASE_KEY_ALIAS")
    val keyPass = readSigningField("keyPassword", "CATBIRD_RELEASE_KEY_PASSWORD")

    val allowDebugFallback =
        providers
            .gradleProperty("catbirdAllowDebugReleaseSigning")
            .map { it.equals("true", ignoreCase = true) }
            .getOrElse(false)
    val requireReleaseSigning =
        providers
            .gradleProperty("catbirdRequireReleaseSigning")
            .map { it.equals("true", ignoreCase = true) }
            .getOrElse(false) ||
            System.getenv("CATBIRD_REQUIRE_RELEASE_SIGNING").equals("true", ignoreCase = true)

    val setupHint =
        buildString {
            appendLine("Configure production release signing via gitignored Catbird/keystore.properties")
            appendLine("  (storeFile, storePassword, keyAlias, keyPassword) or environment variables:")
            appendLine("  CATBIRD_RELEASE_STORE_FILE, CATBIRD_RELEASE_STORE_PASSWORD,")
            appendLine("  CATBIRD_RELEASE_KEY_ALIAS, CATBIRD_RELEASE_KEY_PASSWORD.")
            append("For local-only release testing with ~/.android/debug.keystore, pass -PcatbirdAllowDebugReleaseSigning=true.")
        }

    val hasAnyCredential = listOf(storePath, storePass, alias, keyPass).any { it != null }
    if (hasAnyCredential) {
        val problems = mutableListOf<String>()
        val resolvedStoreFile =
            if (storePath == null) {
                problems += "missing storeFile (keystore.properties:storeFile or CATBIRD_RELEASE_STORE_FILE)"
                null
            } else {
                val candidate = File(storePath).let { if (it.isAbsolute) it else rootProject.file(storePath) }
                if (!candidate.isFile) {
                    problems += "storeFile does not exist or is not a file: ${candidate.path}"
                    null
                } else {
                    candidate
                }
            }
        if (storePass == null) {
            problems += "missing storePassword (keystore.properties:storePassword or CATBIRD_RELEASE_STORE_PASSWORD)"
        }
        if (alias == null) {
            problems += "missing keyAlias (keystore.properties:keyAlias or CATBIRD_RELEASE_KEY_ALIAS)"
        }
        if (keyPass == null) {
            problems += "missing keyPassword (keystore.properties:keyPassword or CATBIRD_RELEASE_KEY_PASSWORD)"
        }
        if (problems.isNotEmpty()) {
            return ReleaseSigningResolution(
                validationError =
                    "Incomplete or invalid release signing configuration:\n" +
                        problems.joinToString("\n") { "  - $it" } + "\n$setupHint",
            )
        }
        return ReleaseSigningResolution(
            storeFile = resolvedStoreFile,
            storePassword = storePass,
            keyAlias = alias,
            keyPassword = keyPass,
        )
    }

    if (requireReleaseSigning) {
        return ReleaseSigningResolution(
            validationError =
                "Release signing is required (catbirdRequireReleaseSigning / CATBIRD_REQUIRE_RELEASE_SIGNING) " +
                    "but no release signing credentials were provided.\n$setupHint",
        )
    }

    if (allowDebugFallback) {
        val debugKeystore = File(System.getProperty("user.home"), ".android/debug.keystore")
        if (!debugKeystore.isFile) {
            return ReleaseSigningResolution(
                validationError =
                    "-PcatbirdAllowDebugReleaseSigning=true was set, but debug keystore was not found at " +
                        "${debugKeystore.absolutePath}.\n$setupHint",
            )
        }
        return ReleaseSigningResolution(
            storeFile = debugKeystore,
            storePassword = "android",
            keyAlias = "androiddebugkey",
            keyPassword = "android",
            usingLocalDebugFallback = true,
        )
    }

    return ReleaseSigningResolution(
        validationError = "Release signing credentials are missing. Release builds fail closed by default.\n$setupHint",
    )
}

val releaseSigningResolution = resolveReleaseSigning()
val requireReleaseSigningFlag =
    providers
        .gradleProperty("catbirdRequireReleaseSigning")
        .map { it.equals("true", ignoreCase = true) }
        .getOrElse(false) ||
        System.getenv("CATBIRD_REQUIRE_RELEASE_SIGNING").equals("true", ignoreCase = true)

if (requireReleaseSigningFlag && releaseSigningResolution.validationError != null) {
    throw GradleException(releaseSigningResolution.validationError)
}

val resolvedVersionCode: Int =
    run {
        val raw =
            providers.gradleProperty("catbirdVersionCode").orNull?.trim()
                ?: providers.environmentVariable("CATBIRD_VERSION_CODE").orNull?.trim()
        if (raw.isNullOrEmpty()) {
            1
        } else {
            raw.toIntOrNull()?.takeIf { it > 0 }
                ?: throw GradleException("Invalid catbirdVersionCode / CATBIRD_VERSION_CODE '$raw': expected a positive integer")
        }
    }

val resolvedVersionName: String =
    run {
        val raw =
            providers.gradleProperty("catbirdVersionName").orNull?.trim()
                ?: providers.environmentVariable("CATBIRD_VERSION_NAME").orNull?.trim()
        if (raw.isNullOrEmpty()) {
            "1.0.0"
        } else {
            raw
        }
    }

android {
    namespace = "blue.catbird"
    compileSdk =
        libs.versions.compileSdk
            .get()
            .toInt()
    compileSdkMinor =
        libs.versions.compileSdkMinor
            .get()
            .toInt()
    ndkVersion = libs.versions.ndk.get()
    defaultConfig {
        applicationId = "blue.catbird"
        minSdk =
            libs.versions.minSdk
                .get()
                .toInt()
        targetSdk =
            libs.versions.targetSdk
                .get()
                .toInt()
        versionCode = resolvedVersionCode
        versionName = resolvedVersionName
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
            buildConfigString(localBuildSetting("CATBIRD_FIREBASE_APPLICATION_ID", providers)),
        )
        buildConfigField(
            "String",
            "CATBIRD_FIREBASE_API_KEY",
            buildConfigString(localBuildSetting("CATBIRD_FIREBASE_API_KEY", providers)),
        )
        buildConfigField(
            "String",
            "CATBIRD_FIREBASE_PROJECT_ID",
            buildConfigString(localBuildSetting("CATBIRD_FIREBASE_PROJECT_ID", providers)),
        )
        buildConfigField(
            "String",
            "CATBIRD_FIREBASE_GCM_SENDER_ID",
            buildConfigString(localBuildSetting("CATBIRD_FIREBASE_GCM_SENDER_ID", providers)),
        )
        buildConfigField(
            "String",
            "CATBIRD_FIREBASE_STORAGE_BUCKET",
            buildConfigString(localBuildSetting("CATBIRD_FIREBASE_STORAGE_BUCKET", providers)),
        )

        testInstrumentationRunner = "blue.catbird.ProtocolFixtureTestRunner"

        vectorDrawables {
            useSupportLibrary = true
        }
    }

    signingConfigs {
        create("release") {
            if (releaseSigningResolution.validationError == null) {
                storeFile = releaseSigningResolution.storeFile
                storePassword = releaseSigningResolution.storePassword
                keyAlias = releaseSigningResolution.keyAlias
                keyPassword = releaseSigningResolution.keyPassword
                if (releaseSigningResolution.usingLocalDebugFallback) {
                    logger.warn(
                        "Release signing: -PcatbirdAllowDebugReleaseSigning=true is active — " +
                            "signing release build with ~/.android/debug.keystore (LOCAL TESTING ONLY — DO NOT SHIP)",
                    )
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
            ndk {
                abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
                debugSymbolLevel = "SYMBOL_TABLE"
            }
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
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

    lint {
        abortOnError = true
        warningsAsErrors = true
        checkReleaseBuilds = true
        lintConfig = file("lint.xml")
        baseline = file("lint-baseline.xml")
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
                val isMacArm64 =
                    System.getProperty("os.name").startsWith("Mac") &&
                        System.getProperty("os.arch") in setOf("aarch64", "arm64")
                // Isolate instrumented Robolectric/MockK classes and avoid the
                // observed optimizing-JIT stalls on macOS ARM64. Test-only.
                if (isMacArm64) {
                    it.jvmArgs("-XX:TieredStopAtLevel=1")
                }
                it.maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1)
                it.forkEvery = if (isMacArm64) 1 else 4
                it.systemProperty("robolectric.logging.enabled", "false")
                it.jvmArgumentProviders.add(
                    CommandLineArgumentProvider {
                        val candidate = hostCatbirdMlsDylibFile()
                        if (candidate.isFile) {
                            listOf(
                                "-Djna.library.path=${candidate.parentFile.absolutePath}",
                                "-Duniffi.component.catbird_mls.libraryOverride=${candidate.absolutePath}",
                                "-Duniffi.component.catbird_android_fixture.libraryOverride=${candidate.absolutePath}",
                            )
                        } else {
                            emptyList()
                        }
                    },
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
            excludes +=
                listOf(
                    "lib/armeabi/*",
                    "lib/mips/*",
                    "lib/mips64/*",
                )
        }
    }

    // Pkl-generated Catbird brand token sources are committed under
    // src/generated/brand/kotlin so standalone builds and CI do not require
    // `pkl` or `pkl-codegen-kotlin`. Pass -PcatbirdRegenerateBrandTokens=true
    // (or run :app:postProcessBrandTokens) after updating docs/brand/tokens/*.pkl.
    sourceSets["test"].kotlin.srcDir("src/sharedTest/kotlin")
    sourceSets["androidTest"].kotlin.srcDir("src/sharedTest/kotlin")
    sourceSets["androidTest"].assets.srcDir(
        layout.buildDirectory
            .dir("generated/testPushAssets")
            .get()
            .asFile,
    )
    sourceSets["androidTest"].jniLibs.srcDir(
        layout.buildDirectory
            .dir("generated/testProtocolJni")
            .get()
            .asFile,
    )
    fixtureRes?.let { sourceSets["debug"].res.srcDir(it) }
    providers.gradleProperty("catbirdGolden50Dir").orNull?.let { corpus ->
        require(file(corpus).resolve("MANIFEST.sha256").isFile) { "Golden-50 manifest missing from $corpus" }
        sourceSets["androidTest"].assets.srcDir(corpus)
    }
    sourceSets["main"].kotlin.srcDirs(
        "src/generated/brand/kotlin",
    )
}

baselineProfile {
    automaticGenerationDuringBuild = false
    saveInSrc = true
    baselineProfileOutputDir = "src/main/baselineProfiles"
}

ktlint {
    android.set(true)
    ignoreFailures.set(false)
    baseline.set(file("config/ktlint/baseline.xml"))
    filter {
        exclude { element ->
            val path = element.file.path.replace('\\', '/')
            path.contains("/build/") ||
                path.contains("/src/generated/") ||
                path.contains("/src/sharedTest/kotlin/uniffi/")
        }
    }
}

detekt {
    buildUponDefaultConfig = true
    allRules = false
    config.setFrom(rootProject.file("config/detekt/detekt.yml"))
    baseline = file("config/detekt/detekt-baseline.xml")
    source.setFrom(
        files(
            "src/main/kotlin",
            "src/test/kotlin",
            "src/androidTest/java",
            fileTree("src/sharedTest/kotlin") {
                exclude("uniffi/**")
            },
        ),
    )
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
    val extra =
        listOf(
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

val defaultTokensDir =
    file("${rootProject.projectDir}/../../docs/brand/tokens").let { canonical ->
        if (canonical.exists()) canonical else file("${rootProject.projectDir}/../../../../Catbird+Petrel/docs/brand/tokens")
    }
val tokensDir =
    providers
        .gradleProperty("catbirdBrandTokensDir")
        .map { file(it) }
        .getOrElse(defaultTokensDir)
val brandOutputRoot = layout.buildDirectory.dir("generated/source/brand/main")
val brandAssetDir = layout.projectDirectory.dir("src/main/assets/brand")
val brandPkgDir = layout.buildDirectory.dir("generated/source/brand/main/kotlin/blue/catbird/brand")
val committedBrandPkgDir = layout.projectDirectory.dir("src/generated/brand/kotlin/blue/catbird/brand")
val regenerateBrandTokens =
    providers
        .gradleProperty("catbirdRegenerateBrandTokens")
        .map { it.equals("true", ignoreCase = true) }
        .getOrElse(false)

val generateBrandKotlin =
    tasks.register<Exec>("generateBrandKotlin") {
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
            "--working-dir",
            rootProject.projectDir.absolutePath,
            "--rename",
            "catbird=blue.catbird.brand",
            "-o",
            outputRoot.absolutePath,
            "$tokensDir/Color.pkl",
            "$tokensDir/Space.pkl",
            "$tokensDir/Radius.pkl",
            "$tokensDir/Type.pkl",
            "$tokensDir/Motion.pkl",
            "$tokensDir/Material.pkl",
        )
        inputs.dir(tokensDir)
        outputs.dir(outputRoot)
    }

val generateBrandJson =
    tasks.register<Exec>("generateBrandJson") {
        description = "pkl eval Catbird.pkl → src/main/assets/brand/tokens.json"
        workingDir = rootProject.projectDir
        val outputFile = brandAssetDir.file("tokens.json").asFile
        val stdoutBuffer = ByteArrayOutputStream()
        doFirst {
            outputFile.parentFile.mkdirs()
            stdoutBuffer.reset()
            standardOutput = stdoutBuffer
        }
        commandLine(
            pklBin,
            "eval",
            "--format",
            "json",
            File(tokensDir, "Catbird.pkl").absolutePath,
        )
        doLast {
            val tempFile = File.createTempFile("tokens-", ".json.tmp", outputFile.parentFile)
            try {
                tempFile.writeBytes(stdoutBuffer.toByteArray())
                try {
                    Files.move(
                        tempFile.toPath(),
                        outputFile.toPath(),
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING,
                    )
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(
                        tempFile.toPath(),
                        outputFile.toPath(),
                        StandardCopyOption.REPLACE_EXISTING,
                    )
                }
            } catch (e: Throwable) {
                tempFile.delete()
                throw e
            }
        }
        inputs.dir(tokensDir)
        outputs.file(outputFile)
    }

val postProcessBrandTokens =
    tasks.register<Exec>("postProcessBrandTokens") {
        description = "Inject @Serializable + emit BrandConstants.kt and sync into src/generated/brand/kotlin"
        dependsOn(generateBrandKotlin, generateBrandJson)
        workingDir = rootProject.projectDir
        val stagingDir = brandPkgDir.get().asFile
        val committedDir = committedBrandPkgDir.asFile
        commandLine(
            "python3",
            "${rootProject.projectDir}/scripts/post-process-brand.py",
            stagingDir.absolutePath,
            brandAssetDir.file("tokens.json").asFile.absolutePath,
        )
        doLast {
            committedDir.mkdirs()
            val emitted = stagingDir.listFiles { file -> file.isFile && file.extension == "kt" }.orEmpty()
            check(emitted.isNotEmpty()) { "postProcessBrandTokens produced no .kt files in ${stagingDir.absolutePath}" }
            val emittedNames = emitted.map { it.name }.toSet()
            committedDir
                .listFiles { file -> file.isFile && file.extension == "kt" && file.name !in emittedNames }
                ?.forEach { stale -> stale.delete() }
            emitted.forEach { srcFile ->
                srcFile.copyTo(File(committedDir, srcFile.name), overwrite = true)
            }
        }
        inputs.dir(brandOutputRoot)
        inputs.file(brandAssetDir.file("tokens.json"))
        outputs.dir(brandOutputRoot)
        outputs.dir(committedBrandPkgDir)
    }

val verifyReleaseSigningConfig by tasks.registering {
    group = "verification"
    description = "Fails closed before release packaging if production release signing credentials are missing or invalid."
    doLast {
        releaseSigningResolution.validationError?.let { errorMessage ->
            throw GradleException(errorMessage)
        }
    }
}

val releaseSigningGuardedTasks =
    setOf(
        "validateSigningRelease",
        "packageRelease",
        "packageReleaseBundle",
        "signReleaseBundle",
        "assembleRelease",
        "bundleRelease",
    )
tasks.matching { it.name in releaseSigningGuardedTasks }.configureEach {
    dependsOn(verifyReleaseSigningConfig)
}

if (regenerateBrandTokens) {
    tasks.named("preBuild") {
        dependsOn(postProcessBrandTokens)
    }

    tasks.matching { it.name.startsWith("ksp") }.configureEach {
        dependsOn(postProcessBrandTokens)
    }
}

dependencies {
    implementation(libs.okhttp)
    // Desugaring for Java 8+ APIs
    coreLibraryDesugaring(libs.core.jdk.desugaring)

    // Module dependencies
    implementation(project(":mlsffi"))
    implementation(project(":petrel-kotlin"))
    implementation(project(":petrel-ozone-kotlin"))
    implementation(project(":petrel-catbird-kotlin"))
    // Petrel K-256 signing/keygen runs in libsecp256k1 via JNI; the SDK ships no Android natives
    // when consumed as a source subproject, so the app supplies them (missing => NativeSecp256k1UnavailableException).
    // Petrel's secp256k1-kmp-jvm 0.26.0 already bundles the three jni-common classes, so exclude the legacy 0.24.0 jar.
    implementation(libs.secp256k1.kmp.jni.android) {
        exclude(group = "fr.acinq.secp256k1", module = "secp256k1-kmp-jni-common")
    }

    // AndroidX Core
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.emoji2.emojipicker)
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

    // SQLCipher is used only by LegacyAccountDeletionUpgradeTest in androidTest.
    // Production MLS encryption lives in Rust libcatbird_mls.so (sqlite3mc / sqlcipher).
    androidTestImplementation(libs.sqlcipher.android)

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
    // hCaptcha (signup)
    implementation(libs.hcaptcha.sdk)
    // hCaptcha still requests Jackson 2.13.5. Align its JSON runtime on the
    // maintained compatible 2.x line rather than retaining vulnerable transitives.
    implementation(platform(libs.jackson.bom))
    implementation(libs.jackson.core)

    // Security
    implementation(libs.androidx.security.crypto)
    implementation(libs.androidx.biometric)

    // Browser (Chrome Custom Tabs for OAuth)
    implementation(libs.androidx.browser)

    // Firebase Cloud Messaging (configured manually; no Google Services plugin required)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)

    // Google Play Billing (one-time consumable tip jar)
    implementation(libs.play.billing.ktx)

    // Google Fonts
    implementation(libs.androidx.compose.ui.text.google.fonts)

    // ProfileInstaller for ART Ahead-Of-Time profile installation
    implementation(libs.androidx.profileinstaller)
    baselineProfile(project(":baselineprofile"))

    // Testing
    // Standard JVM JNA JAR (includes darwin-aarch64 / linux-x86-64 libjnidispatch) so host-JVM
    // unit tests execute real UniFFI/JNA calls against host libcatbird_mls without MockK; APK
    // builds continue to package :mlsffi's Android-only jna@aar.
    testImplementation(libs.jna)
    testImplementation(libs.jackson.databind)
    testImplementation(libs.mockk)
    testImplementation(libs.ktor.client.mock)
    testImplementation(libs.robolectric)
    testImplementation(libs.junit)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestCompileOnly("net.java.dev.jna:jna:${libs.versions.jna.get()}@aar")
    androidTestImplementation(libs.tink.android)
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

val enableNativeTests =
    providers
        .gradleProperty("catbirdEnableNativeTests")
        .map { it.equals("true", ignoreCase = true) }
        .getOrElse(false)

fun hostCatbirdMlsDylibFile(): File {
    val explicit =
        System
            .getenv("CATBIRD_MLS_HOST_DYLIB")
            ?.takeIf { it.isNotBlank() }
            ?.let(::File)
    if (explicit != null) {
        return explicit
    }
    val hostName = System.mapLibraryName("catbird_android_fixture")
    return rootProject.file("mlsffi/build/host-jna/$hostName")
}

fun resolveCatbirdMlsSdkDir(): File {
    val explicit = System.getenv("CATBIRD_MLS_DIR")?.takeIf { it.isNotBlank() }?.let(::File)
    if (explicit != null) {
        return explicit
    }
    val siblingRoot = providers.gradleProperty("catbirdSiblingWorkspaceRoot").orNull?.takeIf { it.isNotBlank() }
    if (siblingRoot != null) {
        return File(siblingRoot, "catbird-mls")
    }
    return rootProject.file("../../catbird-mls")
}

fun registerProtocolFixtureTask(
    name: String,
    platform: String,
    destination: File,
    libraryName: String,
) = tasks.register<Exec>(name) {
    val sdk = resolveCatbirdMlsSdkDir()
    val fixture = rootProject.file("mlsffi/test-fixture")
    inputs.files(
        fixture.resolve("Cargo.toml.in"),
        fixture.resolve("build.sh"),
        fixture.resolve("src/lib.rs"),
        sdk.resolve("Cargo.lock"),
        sdk.resolve("Cargo.toml"),
        rootProject.file("mlsffi/native-packaged-manifest.json"),
    )
    inputs.dir(sdk.resolve("src"))
    outputs.file(destination.resolve(libraryName))
    environment("CATBIRD_MLS_DIR", sdk.absolutePath)
    commandLine("bash", fixture.resolve("build.sh").absolutePath, platform, destination.absolutePath)
    onlyIf {
        platform != "host" || System.getenv("CATBIRD_MLS_HOST_DYLIB")?.let { file(it).isFile } != true
    }
}

val hostProtocolFixture =
    registerProtocolFixtureTask(
        "prepareHostCatbirdMlsDylib",
        "host",
        rootProject.file("mlsffi/build/host-jna"),
        System.mapLibraryName("catbird_android_fixture"),
    )
val androidProtocolFixture =
    registerProtocolFixtureTask(
        "prepareAndroidProtocolFixture",
        "android",
        layout.buildDirectory
            .dir("generated/testProtocolJni/arm64-v8a")
            .get()
            .asFile,
        "libcatbird_android_fixture.so",
    )

val golden50DirOverride =
    providers
        .gradleProperty("catbirdGolden50Dir")
        .orNull
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
val hasGolden50Corpus =
    golden50DirOverride != null || !System.getenv("CATBIRD_GOLDEN_50_DIR").isNullOrBlank()

val testDebugNativeUnitTest =
    tasks.register<org.gradle.api.tasks.testing.Test>("testDebugNativeUnitTest") {
        group = "verification"
        description = "Runs host-JVM native JNA and MLS artifact coherence unit tests (requires host libcatbird_mls)."
        dependsOn(hostProtocolFixture)
        golden50DirOverride?.let { corpusPath ->
            environment("CATBIRD_GOLDEN_50_DIR", file(corpusPath).absolutePath)
        }
        filter {
            includeTestsMatching("blue.catbird.mls.CatbirdMlsNativeJnaBridgeTest")
            includeTestsMatching("blue.catbird.mls.MlsffiArtifactCoherenceTest")
            if (hasGolden50Corpus) {
                includeTestsMatching("blue.catbird.mls.Golden50ConformanceTest")
            }
            isFailOnNoMatchingTests = true
        }
        doFirst {
            val dylib = hostCatbirdMlsDylibFile()
            if (!dylib.isFile) {
                throw GradleException(
                    "Host native MLS library missing at ${dylib.absolutePath}. " +
                        "Provide CATBIRD_MLS_HOST_DYLIB or ensure catbird-mls is checked out.",
                )
            }
        }
    }

tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    if (name == "testDebugNativeUnitTest") {
        return@configureEach
    }
    if (enableNativeTests) {
        dependsOn(hostProtocolFixture)
    } else {
        exclude("**/CatbirdMlsNativeJnaBridgeTest*")
        exclude("**/Golden50ConformanceTest*")
    }
}

tasks.matching { it.name == "mergeDebugAndroidTestJniLibFolders" }.configureEach {
    dependsOn(androidProtocolFixture)
}

// The signed receipt uses trust material with a seven-day freshness limit.
// Export fresh synthetic enrollment state for each instrumentation build.
val exportSignedPushFixture by tasks.registering(Exec::class) {
    val sdk =
        System.getenv("CATBIRD_PUSH_FIXTURE_SDK")?.takeIf { it.isNotBlank() }?.let(::file)
            ?: resolveCatbirdMlsSdkDir()
    val fixture =
        layout.buildDirectory
            .dir("generated/testPushAssets/signed-push")
            .get()
            .asFile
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
    commandLine(
        "cargo",
        "test",
        "--locked",
        "--test",
        "client_live_chat_data_plane",
        "export_apple_push_receipt_fixture",
        "--",
        "--exact",
        "--ignored",
    )
    doLast {
        check(fixture.resolve("receiver.db").length() > 0 && fixture.resolve("wake.json").length() > 0)
    }
}

tasks.matching { it.name == "mergeDebugAndroidTestAssets" }.configureEach {
    dependsOn(exportSignedPushFixture)
}

val verifyLocalizedComposeStrings by tasks.registering {
    group = "verification"
    description = "Fails the build if production Compose Text() calls contain hardcoded user-facing string literals outside @Preview."
    val kotlinSrcDir = file("src/main/kotlin")
    inputs.dir(kotlinSrcDir)
    doLast {
        val textCallRegex = Regex("""(?<![A-Za-z0-9_.])Text\s*\(""")
        val namedArgRegex = Regex("""^([a-zA-Z_][a-zA-Z0-9_]*)\s*=(?!=)""")
        val skipCallPrefixRegex =
            Regex(
                """(?:joinToString|replace|split|startsWith|endsWith|contains|removePrefix|removeSuffix|substringAfter|substringBefore|format|DateTimeFormatter|SimpleDateFormat|Regex|testTag|contentDescription)\s*\([^)]*$""",
            )
        val comparePrefixRegex = Regex("""(?:==|!=)\s*$""")
        val letterRegex = Regex("""[A-Za-z]""")
        val escapeRegex = Regex("""\\[ntr"\\u]|\\u[0-9a-fA-F]{4}""")
        val previewRegex = Regex("""@Preview\b""")
        val funRegex = Regex("""\bfun\b""")

        fun parseKotlinString(
            src: String,
            idx: Int,
        ): Pair<Int, List<Pair<String, String>>>? {
            if (idx + 2 < src.length && src.startsWith("\"\"\"", idx)) return null
            var i = idx + 1
            val n = src.length
            val parts = mutableListOf<Pair<String, String>>()
            val cur = StringBuilder()
            while (i < n) {
                val ch = src[i]
                if (ch == '\\' && i + 1 < n) {
                    cur.append(ch).append(src[i + 1])
                    i += 2
                    continue
                }
                if (ch == '"') {
                    if (cur.isNotEmpty()) parts += "lit" to cur.toString()
                    return (i + 1) to parts
                }
                if (ch == '$' && i + 1 < n) {
                    if (src[i + 1] == '{') {
                        if (cur.isNotEmpty()) {
                            parts += "lit" to cur.toString()
                            cur.clear()
                        }
                        var j = i + 2
                        var depth = 1
                        while (j < n && depth > 0) {
                            when (src[j]) {
                                '{' -> depth++
                                '}' -> depth--
                                '"' -> {
                                    j++
                                    while (j < n) {
                                        if (src[j] == '\\') {
                                            j += 2
                                        } else if (src[j] == '"') {
                                            break
                                        } else {
                                            j++
                                        }
                                    }
                                }
                            }
                            j++
                        }
                        parts += "expr" to src.substring(i + 2, j - 1)
                        i = j
                        continue
                    } else if (src[i + 1].isLetter() || src[i + 1] == '_') {
                        if (cur.isNotEmpty()) {
                            parts += "lit" to cur.toString()
                            cur.clear()
                        }
                        var j = i + 1
                        while (j < n && (src[j].isLetterOrDigit() || src[j] == '_')) j++
                        parts += "expr" to src.substring(i + 1, j)
                        i = j
                        continue
                    }
                }
                cur.append(ch)
                i++
            }
            return null
        }

        fun excludedRanges(src: String): List<IntRange> {
            val ranges = mutableListOf<IntRange>()
            val comments = mutableListOf<IntRange>()
            var i = 0
            val n = src.length
            while (i < n) {
                if (i + 1 < n && src[i] == '/' && src[i + 1] == '/') {
                    val start = i
                    val nl = src.indexOf('\n', i)
                    val end = if (nl == -1) n else nl
                    comments += start until end
                    i = end
                } else if (i + 1 < n && src[i] == '/' && src[i + 1] == '*') {
                    val start = i
                    val close = src.indexOf("*/", i + 2)
                    val end = if (close == -1) n else close + 2
                    comments += start until end
                    i = end
                } else if (src[i] == '"') {
                    if (src.startsWith("\"\"\"", i)) {
                        val close = src.indexOf("\"\"\"", i + 3)
                        i = if (close == -1) n else close + 3
                    } else {
                        i = parseKotlinString(src, i)?.first ?: (i + 1)
                    }
                } else {
                    i++
                }
            }
            ranges += comments
            for (m in previewRegex.findAll(src)) {
                val pos = m.range.first
                if (comments.any { pos in it }) continue
                val funMatch = funRegex.find(src, pos) ?: continue
                val braceStart = src.indexOf('{', funMatch.range.last + 1)
                if (braceStart == -1) continue
                var depth = 0
                var k = braceStart
                while (k < n) {
                    if (src[k] == '{') {
                        depth++
                    } else if (src[k] == '}') {
                        depth--
                        if (depth == 0) {
                            ranges += pos..k
                            break
                        }
                    }
                    k++
                }
            }
            return ranges
        }

        fun extractTextArgSpan(
            src: String,
            parenIdx: Int,
        ): IntRange? {
            var i = parenIdx + 1
            val n = src.length
            while (i < n && src[i].isWhitespace()) i++
            if (src.startsWith("text", i)) {
                var j = i + 4
                while (j < n && src[j].isWhitespace()) j++
                if (j < n && src[j] == '=' && (j + 1 >= n || src[j + 1] != '=')) {
                    i = j + 1
                    while (i < n && src[i].isWhitespace()) i++
                }
            } else {
                val named = namedArgRegex.find(src.substring(i))
                if (named != null && named.groupValues[1] != "text") {
                    var depth = 1
                    var k = i
                    var found = -1
                    while (k < n && depth > 0) {
                        val c = src[k]
                        when (c) {
                            '(', '[', '{' -> depth++
                            ')', ']', '}' -> depth--
                            '"' -> {
                                k = parseKotlinString(src, k)?.first ?: (k + 1)
                                continue
                            }
                            else -> {
                                if (depth == 1 &&
                                    src.startsWith("text", k) &&
                                    (k == 0 || (!src[k - 1].isLetterOrDigit() && src[k - 1] != '_'))
                                ) {
                                    var jj = k + 4
                                    while (jj < n && src[jj].isWhitespace()) jj++
                                    if (jj < n && src[jj] == '=' && (jj + 1 >= n || src[jj + 1] != '=')) {
                                        jj++
                                        while (jj < n && src[jj].isWhitespace()) jj++
                                        found = jj
                                        break
                                    }
                                }
                            }
                        }
                        k++
                    }
                    if (found == -1) return null
                    i = found
                }
            }
            val start = i
            var depth = 0
            var k = i
            while (k < n) {
                val c = src[k]
                if (depth == 0 && (c == ',' || c == ')')) break
                when (c) {
                    '(', '[', '{' -> depth++
                    ')', ']', '}' -> depth--
                    '"' -> {
                        if (src.startsWith("\"\"\"", k)) {
                            val close = src.indexOf("\"\"\"", k + 3)
                            k = if (close == -1) n else close + 3
                            continue
                        }
                        k = parseKotlinString(src, k)?.first ?: (k + 1)
                        continue
                    }
                }
                k++
            }
            return start until k
        }

        val violations = mutableListOf<String>()
        kotlinSrcDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.sortedBy { it.path }.forEach { ktFile ->
            val src = ktFile.readText()
            val excluded = excludedRanges(src)
            for (m in textCallRegex.findAll(src)) {
                if (excluded.any { m.range.first in it }) continue
                val span = extractTextArgSpan(src, m.range.last) ?: continue
                var i = span.first
                while (i <= span.last && i < src.length) {
                    if (src[i] == '"') {
                        val parsed = parseKotlinString(src, i)
                        if (parsed != null) {
                            val (endIdx, parts) = parsed
                            val litText = parts.filter { it.first == "lit" }.joinToString("") { it.second }
                            val cleanLit = escapeRegex.replace(litText, " ")
                            if (letterRegex.containsMatchIn(cleanLit)) {
                                val prefix = src.substring(span.first, i)
                                val after = src.substring(endIdx, (span.last + 1).coerceAtMost(src.length)).trimStart()
                                if (!skipCallPrefixRegex.containsMatchIn(prefix) &&
                                    !comparePrefixRegex.containsMatchIn(prefix) &&
                                    !after.startsWith("->")
                                ) {
                                    val lineNo = src.substring(0, i).count { it == '\n' } + 1
                                    val relPath = ktFile.relativeTo(projectDir).path
                                    val snippet = src.substring(i, endIdx).replace("\n", " ").take(80)
                                    violations +=
                                        "$relPath:$lineNo: Hardcoded Text literal $snippet — use stringResource(...) or pluralStringResource(...)"
                                }
                            }
                            i = endIdx
                            continue
                        }
                    }
                    i++
                }
            }
        }

        if (violations.isNotEmpty()) {
            throw GradleException(
                "Found ${violations.size} hardcoded user-facing Text literal(s) in production Compose code:\n" +
                    violations.joinToString("\n"),
            )
        }
    }
}

tasks.named("check") {
    dependsOn(verifyLocalizedComposeStrings)
}

afterEvaluate {
    val debugUnitTestTask = tasks.findByName("testDebugUnitTest") as? org.gradle.api.tasks.testing.Test
    if (debugUnitTestTask != null) {
        testDebugNativeUnitTest.configure {
            dependsOn(
                "compileDebugUnitTestKotlin",
                "compileDebugUnitTestJavaWithJavac",
                "processDebugUnitTestJavaRes",
            )
            tasks.findByName("generateDebugUnitTestConfig")?.let { dependsOn(it) }
            testClassesDirs = debugUnitTestTask.testClassesDirs
            classpath = debugUnitTestTask.classpath
            jvmArgs = debugUnitTestTask.jvmArgs
            systemProperties(debugUnitTestTask.systemProperties)
            debugUnitTestTask.jvmArgumentProviders.forEach { provider ->
                jvmArgumentProviders.add(provider)
            }
            maxParallelForks = 1
            forkEvery = 1
            testLogging {
                events("started", "passed", "skipped", "failed")
                exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
                showStandardStreams = false
            }
        }
    }
}
