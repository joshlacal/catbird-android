import groovy.json.JsonSlurper
import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

private val mlsAbis = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")

val verifyMlsJniBundle by tasks.registering {
    group = "verification"
    description = "Verifies all packaged libcatbird_mls.so binaries and Kotlin bindings match native-packaged-manifest.json SHA-256 digests."

    val manifestFile = layout.projectDirectory.file("native-packaged-manifest.json").asFile
    val moduleDir = layout.projectDirectory.asFile
    inputs.file(manifestFile)
    inputs.files(
        mlsAbis.map { abi -> layout.projectDirectory.file("src/main/jniLibs/$abi/libcatbird_mls.so") } +
            layout.projectDirectory.file("src/main/kotlin/blue/catbird/mls/catbird_mls.kt")
    )

    doLast {
        if (!manifestFile.isFile) {
            throw GradleException("Missing native-packaged-manifest.json at ${manifestFile.absolutePath}")
        }
        @Suppress("UNCHECKED_CAST")
        val manifest = JsonSlurper().parse(manifestFile) as Map<String, Any?>
        @Suppress("UNCHECKED_CAST")
        val artifacts = manifest["artifacts"] as? Map<String, Map<String, Any?>>
            ?: throw GradleException("native-packaged-manifest.json is missing the 'artifacts' map")

        val requiredPaths = mlsAbis.map { abi -> "src/main/jniLibs/$abi/libcatbird_mls.so" } +
            "src/main/kotlin/blue/catbird/mls/catbird_mls.kt"

        val failures = mutableListOf<String>()
        for (relPath in requiredPaths) {
            val expected = artifacts[relPath]
            if (expected == null) {
                failures += "Manifest missing required entry: $relPath"
                continue
            }
            val expectedBytes = (expected["bytes"] as? Number)?.toLong()
            val expectedSha = expected["sha256"] as? String
            if (expectedBytes == null || expectedSha.isNullOrBlank()) {
                failures += "Manifest entry malformed for $relPath"
                continue
            }
            val target = File(moduleDir, relPath)
            if (!target.isFile) {
                failures += "Missing artifact: $relPath (expected $expectedBytes bytes)"
                continue
            }
            if (target.length() != expectedBytes) {
                failures += "Size mismatch for $relPath: expected $expectedBytes bytes, found ${target.length()} bytes"
                continue
            }
            val digest = MessageDigest.getInstance("SHA-256")
            target.inputStream().use { input ->
                val buffer = ByteArray(1 shl 20)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    digest.update(buffer, 0, read)
                }
            }
            val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
            if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                failures += "SHA-256 mismatch for $relPath: expected $expectedSha, found $actualSha"
            }
        }

        if (failures.isNotEmpty()) {
            throw GradleException(
                "MLS JNI bundle verification failed against native-packaged-manifest.json:\n" +
                    failures.joinToString("\n") { "  - $it" } +
                    "\nRegenerate with: cd Catbird/mlsffi && CMAKE_POLICY_VERSION_MINIMUM=3.5 ./regenerate.sh"
            )
        }
        logger.lifecycle("verifyMlsJniBundle: verified ${requiredPaths.size} artifacts against native-packaged-manifest.json")
    }
}

tasks.matching { it.name.startsWith("merge") && it.name.endsWith("JniLibFolders") }.configureEach {
    dependsOn(verifyMlsJniBundle)
}

android {
    namespace = "blue.catbird.mls"
    compileSdk = libs.versions.compileSdk.get().toInt()
    compileSdkMinor = libs.versions.compileSdkMinor.get().toInt()
    ndkVersion = libs.versions.ndk.get()

    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
        consumerProguardFiles("consumer-rules.pro")

        ndk {
            abiFilters += mlsAbis
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    // regenerate.sh already strips these libraries and records their exact shipped bytes.
    packaging.jniLibs.keepDebugSymbols += "**/libcatbird_mls.so"

    sourceSets {
        getByName("main") {
            // src/generated/kotlin holds emit-contract-version.sh output. It is
            // a separate tree because .gitignore excludes src/main/kotlin/blue/
            // (the UniFFI bindings), and this constant must stay tracked.
            java.srcDirs("src/main/kotlin", "src/generated/kotlin")
            jniLibs.srcDirs("src/main/jniLibs")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        abortOnError = true
        warningsAsErrors = true
        checkReleaseBuilds = true
        lintConfig = file("lint.xml")
        baseline = file("lint-baseline.xml")
    }
}

dependencies {
    implementation("net.java.dev.jna:jna:${libs.versions.jna.get()}@aar")
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.espresso.core)
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}
