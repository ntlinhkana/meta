plugins {
    id("scala")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(17)
}

tasks.withType<ScalaCompile>().configureEach {
    targetCompatibility = "17"
    sourceCompatibility = "17"
    scalaCompileOptions.forkOptions.memoryMaximumSize = "768m"
    scalaCompileOptions.additionalParameters = listOf(
        "-release:17",
        "-language:strictEquality",
        "-opt",
        "-opt-inline:com.kana.meta.scalacore.**",
        "-deprecation",
        "-feature",
        "-Wunused:all",
        "-Wvalue-discard",
        "-Wnonunit-statement",
        "-Wsafe-init",
        "-Wimplausible-patterns",
        "-Werror"
    )
}

dependencies {
    implementation("org.scala-lang:scala3-library_3:3.10.1")
}
