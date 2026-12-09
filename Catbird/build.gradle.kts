/*
 * Copyright 2020 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.allopen) apply false
    alias(libs.plugins.kotlin.parcelize) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.hilt) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.android.test) apply false
    alias(libs.plugins.androidx.baselineprofile) apply false
    alias(libs.plugins.ktlint) apply false
    alias(libs.plugins.detekt) apply false
}

val androidRepoRoot = rootProject.projectDir.parentFile?.canonicalFile
subprojects {
    val subDir = projectDir.canonicalFile
    if (androidRepoRoot != null && !subDir.path.startsWith(androidRepoRoot.path)) {
        layout.buildDirectory.set(rootProject.layout.buildDirectory.dir("external/${project.name}"))
    }
}

tasks.register<Exec>("verifySiblingPins") {
    group = "verification"
    description = "Validates Catbird/sibling-repos.lock.json and checks sibling checkouts for revision drift."
    workingDir = rootProject.projectDir
    val lockfile = rootProject.file("sibling-repos.lock.json")
    val strict = providers.gradleProperty("catbirdStrictSiblingPins")
        .map { it.equals("true", ignoreCase = true) }
        .getOrElse(System.getenv("CI").equals("true", ignoreCase = true))
    val only = providers.gradleProperty("catbirdSiblingOnly").orNull?.trim().orEmpty()
    val workspaceRoot = providers.gradleProperty("catbirdSiblingWorkspaceRoot")
        .map { file(it) }
        .getOrElse(rootProject.projectDir.parentFile.parentFile)

    inputs.file(lockfile)
    val cmd = mutableListOf(
        "python3",
        rootProject.file("scripts/verify-ci-dependencies.py").absolutePath,
        "--lockfile",
        lockfile.absolutePath,
        "checkouts",
        "--workspace-root",
        workspaceRoot.absolutePath,
    )
    if (only.isNotEmpty()) {
        cmd += listOf("--only", only)
    }
    if (strict) {
        cmd += "--strict"
    }
    commandLine(cmd)
}

tasks.register("clean", Delete::class) {
    delete(rootProject.layout.buildDirectory)
}
