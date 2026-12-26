import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.variant.BuiltArtifactsLoader
import groovy.json.JsonSlurper
import org.gradle.internal.extensions.stdlib.capitalized
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val keystorePropertiesFile: File = rootProject.file("keystore.properties")
val hasKeystoreProperties = keystorePropertiesFile.exists()
val keystoreProperties = Properties().apply {
    if (hasKeystoreProperties) {
        FileInputStream(keystorePropertiesFile).use { load(it) }
    }
}

val envKeystorePath: String? = System.getenv("META_KEYSTORE_PATH")?.takeIf { it.isNotBlank() }
val envKeystorePassword: String? = System.getenv("META_KEYSTORE_PASSWORD")?.takeIf { it.isNotBlank() }
val envKeyAlias: String? = System.getenv("META_KEY_ALIAS")?.takeIf { it.isNotBlank() }
val envKeyPassword: String? = System.getenv("META_KEY_PASSWORD")?.takeIf { it.isNotBlank() }
val hasEnvKeystore =
    envKeystorePath != null && envKeystorePassword != null && envKeyAlias != null && envKeyPassword != null
val hasReleaseSigning = hasEnvKeystore || hasKeystoreProperties

fun baseCodeForVersion(rawVersion: String): Int {
    val clean = rawVersion.substringBefore('(').substringBefore('-').trim()
    val match = Regex("^(\\d+)\\.(\\d+)").find(clean) ?: return 100000
    val major = match.groupValues[1].toIntOrNull() ?: 1
    val minor = match.groupValues[2].toIntOrNull() ?: 0
    return (major * 100000) + (minor * 10000)
}

val updateJsonFile: File = rootProject.file("update.json")
val manifestRoot: Map<*, *>? = if (updateJsonFile.exists()) {
    runCatching { JsonSlurper().parse(updateJsonFile) as? Map<*, *> }.getOrNull()
} else {
    null
}
val betaChannelMap: Map<*, *>? = manifestRoot?.get("beta") as? Map<*, *>
val stableChannelMap: Map<*, *>? = manifestRoot?.get("stable") as? Map<*, *>
val betaManifestCode: Int = (betaChannelMap?.get("versionCode") as? Number)?.toInt() ?: 0
val stableManifestCode: Int = (stableChannelMap?.get("versionCode") as? Number)?.toInt() ?: 0
val activeChannelMap: Map<*, *>? = if (stableManifestCode >= betaManifestCode) stableChannelMap else betaChannelMap
val manifestVersionName: String =
    (activeChannelMap?.get("versionName") as? String)?.trim()?.ifEmpty { null } ?: "1.0"
val manifestVersionCode: Int =
    (activeChannelMap?.get("versionCode") as? Number)?.toInt() ?: 100011
val manifestBuildNumber: Int =
    (activeChannelMap?.get("buildNumber") as? Number)?.toInt()
        ?: if (manifestVersionCode >= 100000) manifestVersionCode % 10000 else manifestVersionCode

val resolvedBaseVersionName: String =
    providers.gradleProperty("metaVersionName").orNull?.trim()?.ifEmpty { null } ?: manifestVersionName
val propBuildNumber: Int? =
    providers.gradleProperty("metaBuildNumber").orNull?.trim()?.toIntOrNull()
val propVersionCode: Int? =
    providers.gradleProperty("metaVersionCode").orNull?.trim()?.toIntOrNull()
val resolvedVersionCode: Int = when {
    propVersionCode != null -> propVersionCode
    propBuildNumber != null -> {
        if (propBuildNumber >= 100000) propBuildNumber else baseCodeForVersion(resolvedBaseVersionName) + propBuildNumber
    }
    else -> manifestVersionCode
}
val resolvedBuildNumber: Int = when {
    propBuildNumber != null -> propBuildNumber
    propVersionCode != null -> if (propVersionCode >= 100000) propVersionCode % 10000 else propVersionCode
    else -> manifestBuildNumber
}
val resolvedDisplayVersion: String =
    if (resolvedBuildNumber == 0) resolvedBaseVersionName else "${resolvedBaseVersionName}(${resolvedBuildNumber})"
val resolvedApkVersionTag: String =
    if (resolvedBuildNumber == 0) resolvedBaseVersionName else "${resolvedBaseVersionName}_${resolvedBuildNumber}"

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

fun sanitizeBuildConfigString(raw: String, fallback: String): String {
    val clean = Regex("[^A-Za-z0-9._-]").replace(raw.trim(), "")
    return clean.ifEmpty { fallback }
}

val resolvedCommitSha: String = sanitizeBuildConfigString(
    providers.gradleProperty("metaCommitSha").orNull?.trim()?.ifEmpty { null }
        ?: resolveGitRev("rev-parse", "--short=7", "HEAD", fallback = "local"),
    fallback = "local"
)
val resolvedCommitFullSha: String = sanitizeBuildConfigString(
    providers.gradleProperty("metaCommitFullSha").orNull?.trim()?.ifEmpty { null }
        ?: resolveGitRev("rev-parse", "HEAD", fallback = "local"),
    fallback = "local"
)

android {
    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                if (hasEnvKeystore) {
                    storeFile = File(envKeystorePath!!)
                    storePassword = envKeystorePassword!!
                    keyAlias = envKeyAlias!!
                    keyPassword = envKeyPassword!!
                } else {
                    keyAlias = keystoreProperties["keyAlias"] as String
                    keyPassword = keystoreProperties["keyPassword"] as String
                    val rawStorePath = keystoreProperties["storeFile"] as String
                    val candidateFile = File(rawStorePath)
                    storeFile = if (candidateFile.isAbsolute) candidateFile else rootProject.file(rawStorePath)
                    storePassword = keystoreProperties["storePassword"] as String
                }
            }
        }
    }
    compileSdk = 36
    defaultConfig {
        applicationId = "com.kana.meta"
        versionCode = resolvedVersionCode
        versionName = resolvedDisplayVersion
        buildConfigField("String", "GIT_COMMIT_SHA", "\"$resolvedCommitSha\"")
        buildConfigField("String", "GIT_COMMIT_FULL_SHA", "\"$resolvedCommitFullSha\"")
        buildConfigField("boolean", "IS_CELEBI", "false")
        vectorDrawables.useSupportLibrary = true
        proguardFiles("proguard-rules.pro")
    }
    flavorDimensions += "sdk"
    productFlavors {
        create("post28") {
            dimension = "sdk"
            targetSdk = 36
            minSdk = 28
        }
        create("pre28") {
            dimension = "sdk"
            targetSdk = 28
            minSdk = 26
        }
        create("celebi") {
            dimension = "sdk"
            targetSdk = 36
            minSdk = 34
            buildConfigField("boolean", "IS_CELEBI", "true")
        }
    }
    sourceSets {
        getByName("post28") {
            kotlin.directories.add("src/kotlinCore/kotlin")
        }
        getByName("pre28") {
            kotlin.directories.add("src/kotlinCore/kotlin")
        }
        getByName("celebi") {
            kotlin.directories.add("src/celebi/kotlin")
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            optimization {
                keepRules {
                    ignoreFrom("com.github.franmontiel:PersistentCookieJar")
                }
            }
            resValue("string", "app_name", "Meta")
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        getByName("debug") {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            resValue("string", "app_name", "Meta Debug")
        }
        create("RelWithDebInfo") {
            initWith(buildTypes["release"])
            versionNameSuffix = "-relwithdebinfo"
            isDebuggable = true
            isMinifyEnabled = false
            isShrinkResources = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint {
        abortOnError = true
        warningsAsErrors = true
        checkReleaseBuilds = false
        disable += listOf("RestrictedApi", "GradleDependency", "NewerVersionAvailable", "ObsoleteSdkInt")
    }
    bundle {
        language {
            @Suppress("UnstableApiUsage")
            enableSplit = false
        }
    }
    namespace = "com.kana.meta"
    buildFeatures {
        buildConfig = true
        resValues = true
        compose = true
        aidl = true
    }
    androidResources {
        @Suppress("UnstableApiUsage")
        generateLocaleConfig = true
    }
    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
        resources {
            excludes += setOf(
                "**/*.tasty",
                "**/*.semanticdb",
                "library.properties",
                "rootdoc.txt",
                "DebugProbesKt.bin"
            )
        }
    }

}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

composeCompiler {
    includeSourceInformation.set(false)
}

val skipPascalNative: Boolean =
    providers.gradleProperty("skipPascalNative").orNull?.equals("true", ignoreCase = true) == true

val buildPascalNativeLib = tasks.register("buildPascalNativeLib") {
    group = "build"
    description = "Compiles dual-ABI Free Pascal native libraries when FPC and Android NDK are available."
    inputs.files(
        fileTree(rootProject.file("native/pascal/src")),
        fileTree(rootProject.file("native/pascal/tools")),
        rootProject.file("native/pascal/build_android_native.ps1"),
        rootProject.file("native/pascal/build_android_native.sh")
    )
    outputs.files(
        file("src/main/jniLibs/arm64-v8a/libmeta_pascal.so"),
        file("src/main/jniLibs/armeabi-v7a/libmeta_pascal.so")
    )
    onlyIf { !skipPascalNative }
    doLast {
        val osName = System.getProperty("os.name").orEmpty().lowercase()
        val isWindows = osName.contains("win")
        val hasNdk = sequenceOf(
            System.getenv("ANDROID_NDK_HOME"),
            System.getenv("ANDROID_NDK_ROOT"),
            System.getenv("NDK_HOME")
        ).filterNotNull().any { File(it).isDirectory } || run {
            val sdkRoot = if (isWindows) {
                System.getenv("LOCALAPPDATA")?.let { File(it, "Android/Sdk/ndk") }
            } else {
                (System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT"))?.let { File(it, "ndk") }
            }
            sdkRoot?.listFiles()?.any { it.isDirectory } == true
        }
        val hasFpc = if (isWindows) {
            val envFpc = System.getenv("META_FPC_BIN")?.let { File(it, "fpc.exe") }
            (envFpc != null && envFpc.isFile) ||
                File("C:\\FPC\\3.2.4\\bin\\x86_64-win64\\fpc.exe").isFile ||
                File("C:\\FPC\\3.2.4\\bin\\i386-win32\\fpc.exe").isFile ||
                File("C:\\lazarus\\fpc\\3.2.2\\bin\\x86_64-win64\\fpc.exe").isFile
        } else {
            runCatching {
                ProcessBuilder("sh", "-c", "command -v fpc >/dev/null 2>&1").start().waitFor() == 0
            }.getOrDefault(false)
        }
        if (!hasFpc || !hasNdk) {
            logger.lifecycle("[buildPascalNativeLib] FPC or Android NDK not found; skipping native build (Kotlin JVM fallback active).")
            return@doLast
        }
        val cmd = if (isWindows) {
            listOf(
                "powershell",
                "-ExecutionPolicy",
                "Bypass",
                "-File",
                rootProject.file("native/pascal/build_android_native.ps1").absolutePath
            )
        } else {
            listOf(
                "bash",
                rootProject.file("native/pascal/build_android_native.sh").absolutePath
            )
        }
        val proc = ProcessBuilder(cmd)
            .directory(rootProject.projectDir)
            .redirectErrorStream(true)
            .start()
        proc.outputStream.close()
        proc.inputStream.bufferedReader().useLines { lines ->
            lines.forEach { logger.lifecycle(it) }
        }
        val exitCode = proc.waitFor()
        if (exitCode != 0) {
            throw GradleException("buildPascalNativeLib failed with exit code $exitCode")
        }
    }
}

val skipRootdNative: Boolean =
    providers.gradleProperty("skipRootdNative").orNull?.equals("true", ignoreCase = true) == true

val buildRootdNative = tasks.register("buildRootdNative") {
    group = "build"
    description = "Compiles dual-ABI native meta_rootd helper daemon when Android NDK is available."
    inputs.files(
        fileTree(rootProject.file("native/rootd/src")),
        rootProject.file("native/rootd/build_rootd.ps1"),
        rootProject.file("native/rootd/build_rootd.sh")
    )
    outputs.files(
        file("src/main/assets/bin/arm64-v8a/meta_rootd"),
        file("src/main/assets/bin/armeabi-v7a/meta_rootd"),
        file("src/main/assets/bin/rootd_sha256.properties")
    )
    onlyIf { !skipRootdNative }
    doLast {
        val osName = System.getProperty("os.name").orEmpty().lowercase()
        val isWindows = osName.contains("win")
        val hasNdk = sequenceOf(
            System.getenv("ANDROID_NDK_HOME"),
            System.getenv("ANDROID_NDK_ROOT"),
            System.getenv("NDK_HOME")
        ).filterNotNull().any { File(it).isDirectory } || run {
            val sdkRoot = if (isWindows) {
                System.getenv("LOCALAPPDATA")?.let { File(it, "Android/Sdk/ndk") }
            } else {
                (System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT"))?.let { File(it, "ndk") }
            }
            sdkRoot?.listFiles()?.any { it.isDirectory } == true
        }
        if (!hasNdk) {
            logger.lifecycle("[buildRootdNative] Android NDK not found; skipping meta_rootd build.")
            return@doLast
        }
        val cmd = if (isWindows) {
            listOf(
                "powershell",
                "-ExecutionPolicy",
                "Bypass",
                "-File",
                rootProject.file("native/rootd/build_rootd.ps1").absolutePath
            )
        } else {
            listOf(
                "bash",
                rootProject.file("native/rootd/build_rootd.sh").absolutePath
            )
        }
        val proc = ProcessBuilder(cmd)
            .directory(rootProject.projectDir)
            .redirectErrorStream(true)
            .start()
        proc.outputStream.close()
        proc.inputStream.bufferedReader().useLines { lines ->
            lines.forEach { logger.lifecycle(it) }
        }
        val exitCode = proc.waitFor()
        if (exitCode != 0) {
            throw GradleException("buildRootdNative failed with exit code $exitCode")
        }
    }
}

androidComponents {
    var apkFolder = layout.buildDirectory.dir("outputs/apk").get()
    var deleteFolder = tasks.register<Delete>("deleteReleaseAPKs") {
        delete(apkFolder.dir("release"))
    }
    tasks.named("preBuild") {
        dependsOn(buildPascalNativeLib)
        dependsOn(buildRootdNative)
    }
    tasks.named("assemble") {
        dependsOn(deleteFolder)
    }
    onVariants { variant ->
        val genManifestTask = tasks.register<GenerateRootdManifestTask>(
            "generateRootdManifest${variant.name.capitalized()}"
        ) {
            dependsOn(buildRootdNative)
            arm64Binary.set(file("src/main/assets/bin/arm64-v8a/meta_rootd"))
            armv7Binary.set(file("src/main/assets/bin/armeabi-v7a/meta_rootd"))
        }
        variant.sources.kotlin?.addGeneratedSourceDirectory(
            genManifestTask,
            GenerateRootdManifestTask::outputDir
        )
        var suffix = ""
        if (variant.flavorName == "pre28") {
            suffix += "_pre28"
        } else if (variant.flavorName == "celebi") {
            suffix += "_Celebi"
        }
        if (variant.buildType == "debug") {
            suffix += "_debug"
        } else if (variant.buildType == "RelWithDebInfo") {
            suffix += "_relwithdebinfo"
        }
        var renameTask =
            tasks.register<CreateRenamedApk>("createRenamedApk${variant.flavorName?.capitalized()}${variant.buildType?.capitalized()}") {
                this.apkFolder.set(variant.artifacts.get(SingleArtifact.APK))
                this.builtArtifactsLoader.set(variant.artifacts.getBuiltArtifactsLoader())
                this.versionName.set(resolvedApkVersionTag)
                this.suffix.set(suffix)
            }.get()
        tasks.whenTaskAdded {
            if (name == "assemble${variant.flavorName?.capitalized()}${variant.buildType?.capitalized()}") {
                finalizedBy(renameTask)
            } else if (name == "assemble") {
                dependsOn(renameTask)
            }
        }
    }
    beforeVariants {
        it.enableAndroidTest = false
    }
}


dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.01.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("androidx.navigation:navigation-compose:2.9.6")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-collections-immutable:0.5.2")
    implementation("io.coil-kt.coil3:coil-compose:3.3.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.3.0")
    implementation("io.coil-kt.coil3:coil-gif:3.3.0")
    implementation("com.airbnb.android:lottie-compose:6.7.1")

    implementation("androidx.appcompat:appcompat:1.8.0")
    implementation("androidx.documentfile:documentfile:1.1.0")
    implementation("androidx.fragment:fragment:1.9.1")
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    implementation("androidx.core:core-splashscreen:1.2.0")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.webkit:webkit:1.13.0")
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")

    implementation("com.squareup.okhttp3:okhttp:5.4.0")
    implementation("com.github.franmontiel:PersistentCookieJar:v1.0.1")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")

    "celebiImplementation"(project(":core-scala"))
}

abstract class GenerateRootdManifestTask : DefaultTask() {
    @get:InputFile
    @get:Optional
    abstract val arm64Binary: RegularFileProperty

    @get:InputFile
    @get:Optional
    abstract val armv7Binary: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        fun hashOrEmpty(file: File?): String {
            if (file == null || !file.isFile) return ""
            val md = MessageDigest.getInstance("SHA-256")
            val digest = md.digest(file.readBytes())
            val sb = StringBuilder(digest.size * 2)
            for (b in digest) {
                sb.append(String.format("%02x", b.toInt() and 0xFF))
            }
            return sb.toString()
        }
        val arm64Sha = hashOrEmpty(arm64Binary.orNull?.asFile)
        val armv7Sha = hashOrEmpty(armv7Binary.orNull?.asFile)
        val pkgDir = File(outputDir.asFile.get(), "com/kana/meta/data/root")
        pkgDir.mkdirs()
        val outFile = File(pkgDir, "RootdBinaryManifest.kt")
        outFile.writeText(
            """
            package com.kana.meta.data.root

            internal object RootdBinaryManifest {
                const val ARM64_SHA256: String = "$arm64Sha"
                const val ARMV7_SHA256: String = "$armv7Sha"
            }
            """.trimIndent() + "\n"
        )
    }
}



abstract class CreateRenamedApk : DefaultTask() {
    @get:InputFiles
    abstract val apkFolder: DirectoryProperty

    @get:Internal
    abstract val builtArtifactsLoader: Property<BuiltArtifactsLoader>

    @get:Input
    abstract val versionName: Property<String>

    @get:Input
    abstract val suffix: Property<String>

    @TaskAction
    fun taskAction() {
        val builtArtifacts = builtArtifactsLoader.get().load(apkFolder.get())
            ?: throw RuntimeException("Cannot load APKs")
        val suffixStr = suffix.get()
        val newName = "Meta_${versionName.get()}$suffixStr.apk"
        val outDir = apkFolder.asFile.get()
        val stalePattern = Regex("^Meta_[A-Za-z0-9.]+(?:_\\d+)?${Regex.escape(suffixStr)}\\.apk$")
        outDir.listFiles()?.forEach { existing ->
            if (existing.isFile && existing.name != newName && stalePattern.matches(existing.name)) {
                existing.delete()
            }
        }
        val newFile = outDir.resolve(newName)
        File(builtArtifacts.elements.single().outputFile).copyTo(newFile, overwrite = true)
        if (!suffixStr.contains("_debug") && !suffixStr.contains("_relwithdebinfo")) {
            val releaseDir = apkFolder.get().asFile.parentFile.parentFile.resolve("release")
            releaseDir.mkdirs()
            releaseDir.listFiles()?.forEach { existing ->
                if (existing.isFile && existing.name != newName && stalePattern.matches(existing.name)) {
                    existing.delete()
                }
            }
            val releaseFolder = releaseDir.resolve(newName)
            newFile.copyTo(releaseFolder, overwrite = true)
        }
    }
}
