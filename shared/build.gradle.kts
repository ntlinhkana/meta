import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.kotlinSerialization)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

abstract class GenerateAppGitBuildInfoTask : DefaultTask() {
    @get:Input
    abstract val commitSha: Property<String>

    @get:Input
    abstract val commitFullSha: Property<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val dir = outputDir.get().asFile.resolve("com/kana/meta/data/update")
        dir.mkdirs()
        val sha = commitSha.get()
        val fullSha = commitFullSha.get()
        dir.resolve("AppGitBuildInfo.kt").writeText(
            """
            package com.kana.meta.data.update

            internal object AppGitBuildInfo {
                const val GIT_COMMIT_SHA: String = "$sha"
                const val GIT_COMMIT_FULL_SHA: String = "$fullSha"
            }
            """.trimIndent() + "\n"
        )
    }
}

fun resolveGitRev(vararg args: String, fallback: String): String {
    return runCatching {
        val proc = ProcessBuilder(listOf("git") + args.toList())
            .directory(rootProject.projectDir)
            .redirectErrorStream(true)
            .start()
        val text = proc.inputStream.bufferedReader().readText().trim()
        if (proc.waitFor() == 0 && text.isNotEmpty()) text else fallback
    }.getOrDefault(fallback)
}

fun sanitizeBuildInfoValue(raw: String, fallback: String): String {
    val clean = Regex("[^A-Za-z0-9._-]").replace(raw.trim(), "")
    return clean.ifEmpty { fallback }
}

val resolvedCommitSha: String = sanitizeBuildInfoValue(
    providers.gradleProperty("metaCommitSha").orNull?.trim()?.ifEmpty { null }
        ?: resolveGitRev("rev-parse", "--short=7", "HEAD", fallback = "unknown"),
    fallback = "unknown"
)

val resolvedCommitFullSha: String = sanitizeBuildInfoValue(
    providers.gradleProperty("metaCommitFullSha").orNull?.trim()?.ifEmpty { null }
        ?: resolveGitRev("rev-parse", "HEAD", fallback = "unknown"),
    fallback = "unknown"
)

val generateAppGitBuildInfo = tasks.register<GenerateAppGitBuildInfoTask>("generateAppGitBuildInfo") {
    commitSha.set(resolvedCommitSha)
    commitFullSha.set(resolvedCommitFullSha)
    outputDir.set(layout.buildDirectory.dir("generated/source/gitBuildInfo/commonMain/kotlin"))
}

kotlin {
    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }

    jvm {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    listOf(
        iosArm64() to rootProject.file("native/pascal/build/ios-arm64"),
        iosSimulatorArm64() to rootProject.file("native/pascal/build/ios-sim-arm64")
    ).forEach { (iosTarget, pascalLibDir) ->
        iosTarget.compilations.getByName("main") {
            cinterops.create("sqlite3") {
                definitionFile.set(project.file("src/iosMain/nativeInterop/cinterop/sqlite3.def"))
                packageName("com.kana.meta.platform.sqlite3")
            }
            cinterops.create("meta_pascal") {
                definitionFile.set(project.file("src/iosMain/nativeInterop/cinterop/meta_pascal.def"))
                packageName("com.kana.meta.platform.pascal")
                includeDirs(rootProject.file("native/pascal/include"))
                extraOpts("-libraryPath", pascalLibDir.absolutePath)
            }
            cinterops.create("ios_net") {
                definitionFile.set(project.file("src/iosMain/nativeInterop/cinterop/meta_ios_net.def"))
                packageName("com.kana.meta.platform.iosnet")
            }
        }
        iosTarget.binaries.all {
            linkerOpts("-L${pascalLibDir.absolutePath}", "-lmeta_pascal")
        }
        iosTarget.binaries.framework {
            baseName = "ComposeApp"
            isStatic = true
            freeCompilerArgs += "-Xdisable-phases=BuildDFG,DevirtualizationAnalysis,RemoveRedundantCallsToStaticInitializersPhase,PreCodegenInliner,Devirtualization,DCEPhase,EscapeAnalysis"
            linkerOpts("-lsqlite3", "-lz", "-L${pascalLibDir.absolutePath}", "-lmeta_pascal")
        }
    }

    sourceSets {
        commonMain {
            kotlin.srcDir(generateAppGitBuildInfo.flatMap { it.outputDir })
            dependencies {
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.animation)
            implementation(libs.compose.ui)
            implementation(libs.compose.material3)
            implementation(libs.compose.components.resources)

            implementation(libs.navigation.compose)
            implementation(libs.lifecycle.viewmodel.compose)
            implementation(libs.lifecycle.runtime.compose)

            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.collections.immutable)

            implementation(libs.ktor.client.core)
            implementation(libs.coil.compose)
            implementation(libs.coil.network.ktor3)
            implementation(libs.okio)
            implementation(libs.compottie)
            }
        }

        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.ktor.client.mock)
        }

        jvmMain.dependencies {
            implementation(libs.ktor.client.okhttp)
            implementation(libs.sqlite.jdbc)
            implementation(libs.pdfbox)
        }

        iosMain.dependencies {
            implementation(libs.ktor.client.darwin)
        }
    }
}

compose.resources {
    publicResClass = true
    packageOfResClass = "com.kana.meta.resources"
    generateResClass = always
}

composeCompiler {
    includeSourceInformation.set(false)
}
