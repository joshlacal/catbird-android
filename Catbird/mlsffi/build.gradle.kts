import groovy.json.JsonSlurper
import java.io.OutputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.HexFormat

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

private val mlsAbis = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")

val verifyMlsJniBundle by tasks.registering {
    description = "Verify the four generated MLS JNI libraries before packaging them."
    val root = layout.projectDirectory.asFile
    val paths = mlsAbis.map { "src/main/jniLibs/$it/libcatbird_mls.so" }
    val receipt = root.resolve("native-packaged-manifest.json")
    inputs.files(paths.map(root::resolve), receipt)
    doLast {
        val artifacts = (JsonSlurper().parse(receipt) as Map<*, *>)["artifacts"] as Map<*, *>
        for (path in paths) {
            val lib = root.resolve(path)
            check(lib.isFile) { "Missing $path. Run Catbird/mlsffi/regenerate.sh before packaging the Android app." }
            val digest = MessageDigest.getInstance("SHA-256")
            lib.inputStream().use { input ->
                DigestInputStream(input, digest).transferTo(OutputStream.nullOutputStream())
            }
            val expected = (artifacts[path] as? Map<*, *>)?.get("sha256")
            check(HexFormat.of().formatHex(digest.digest()) == expected) {
                "$path differs from its packaged receipt. Run Catbird/mlsffi/regenerate.sh."
            }
        }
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
