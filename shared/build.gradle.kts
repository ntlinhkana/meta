import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.kotlinSerialization)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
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
        }
        iosTarget.binaries.all {
            linkerOpts("-L${pascalLibDir.absolutePath}", "-lmeta_pascal")
        }
        iosTarget.binaries.framework {
            baseName = "ComposeApp"
            isStatic = true
            linkerOpts("-lsqlite3", "-lz", "-L${pascalLibDir.absolutePath}", "-lmeta_pascal")
        }
    }

    sourceSets {
        commonMain.dependencies {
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

        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.ktor.client.mock)
        }

        jvmMain.dependencies {
            implementation(libs.ktor.client.okhttp)
            implementation(libs.sqlite.jdbc)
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
