// The two-device sync client (3.4): plays scripted conflict scenarios against
// a local `wrangler dev`, as several simulated devices. Run it with
// synctest/run.sh, which starts a throwaway Worker first.
plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

dependencies {
    // Resolves to the shared module's jvm target.
    implementation(project(":shared"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.datetime)
    // Reads the JSON values in a dump.
    implementation(libs.kotlinx.serialization.json)
}

application {
    mainClass.set("com.backlog.synctest.MainKt")
    // Ktor logs through SLF4J, which warns when no logger is bound; none is needed here.
    applicationDefaultJvmArgs = listOf("-Dslf4j.internal.verbosity=ERROR")
}

tasks.named<JavaExec>("run") {
    // Paths in arguments are relative to where run.sh was started, not to synctest/.
    workingDir = rootDir
}
