/*
 * Copyright 2022 The Android Open Source Project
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
val snapshotVersion : String? = System.getenv("COMPOSE_SNAPSHOT_ID")

pluginManagement {
    repositories {
        gradlePluginPortal()
        google()
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/") }
        mavenCentral()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        snapshotVersion?.let {
            println("https://androidx.dev/snapshots/builds/$it/artifacts/repository/")
            maven { url = uri("https://androidx.dev/snapshots/builds/$it/artifacts/repository/") }
        }

        google()
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/") }
        mavenCentral()
        maven {
            url = uri("https://jitpack.io")
            content {
                includeGroup("com.github.yalantis")
                includeGroup("com.github.hCaptcha.hcaptcha-android-sdk")
            }
        }
    }
}
fun resolveSiblingKotlinSdkDir(
    propertyName: String,
    canonicalRelativePath: String,
): java.io.File {
    val explicit = providers.gradleProperty(propertyName).orNull
    if (!explicit.isNullOrBlank()) {
        return file(explicit)
    }
    return file(canonicalRelativePath)
}

rootProject.name = "Catbird"
include(":app")
include(":mlsffi")
include(":baselineprofile")
include(":petrel-kotlin")
project(":petrel-kotlin").projectDir = resolveSiblingKotlinSdkDir(
    propertyName = "petrelKotlinDir",
    canonicalRelativePath = "../../Petrel/kotlin",
)
include(":petrel-ozone-kotlin")
project(":petrel-ozone-kotlin").projectDir = project(":petrel-kotlin").projectDir.resolve("ozone")
include(":petrel-catbird-kotlin")
project(":petrel-catbird-kotlin").projectDir = resolveSiblingKotlinSdkDir(
    propertyName = "petrelCatbirdKotlinDir",
    canonicalRelativePath = "../../PetrelCatbird/kotlin",
)
