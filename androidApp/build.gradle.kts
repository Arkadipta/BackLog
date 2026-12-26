import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import java.security.MessageDigest
import java.util.Properties
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    // Navigation's type-safe routes (ui/Routes.kt).
    alias(libs.plugins.kotlin.serialization)
    // Takes the profiles that :baselineprofile makes (8.5).
    alias(libs.plugins.androidx.baselineprofile)
    // Writes res/raw/aboutlibraries.json, which Settings' Open-source licences reads (8.6).
    alias(libs.plugins.aboutlibraries.android)
}

// The one version of both apps (D55), shared with the Mac target.
val appVersion = Properties().apply {
    rootProject.file("version.xcconfig").reader().use { load(it) }
}

// The release key (D55). It and its passwords never go in the repository:
// each comes from a Gradle property (~/.gradle/gradle.properties) or else an
// environment variable. 8.4's Notes say how to make the keystore.
val releaseSigning = mapOf(
    "storeFile" to "BACKLOG_RELEASE_STORE_FILE",
    "storePassword" to "BACKLOG_RELEASE_STORE_PASSWORD",
    "keyAlias" to "BACKLOG_RELEASE_KEY_ALIAS",
    "keyPassword" to "BACKLOG_RELEASE_KEY_PASSWORD",
).mapValues { (name, env) ->
    providers.gradleProperty("backlog.release.$name")
        .orElse(providers.environmentVariable(env))
        .orNull
}
val missingReleaseSigning = releaseSigning.filterValues { it.isNullOrBlank() }.keys
    .map { "backlog.release.$it" }

android {
    namespace = "com.backlog.app"
    compileSdk {
        version = release(libs.versions.androidCompileSdk.get().toInt()) {
            minorApiLevel = libs.versions.androidCompileSdkMinor.get().toInt()
        }
    }

    defaultConfig {
        applicationId = "com.backlog.app"
        minSdk = libs.versions.androidMinSdk.get().toInt()
        targetSdk = libs.versions.androidTargetSdk.get().toInt()
        versionCode = appVersion.getProperty("CURRENT_PROJECT_VERSION").toInt()
        versionName = appVersion.getProperty("MARKETING_VERSION")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildFeatures {
        compose = true
    }

    signingConfigs {
        if (missingReleaseSigning.isEmpty()) {
            create("release") {
                storeFile = file(releaseSigning.getValue("storeFile")!!)
                storePassword = releaseSigning.getValue("storePassword")
                keyAlias = releaseSigning.getValue("keyAlias")
                keyPassword = releaseSigning.getValue("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            // Null without the properties: checkReleaseSigning then stops
            // the build, so it never makes an unsigned APK.
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        // The release build (R8 and all), but signed with the debug key, so it
        // installs over a debug build and keeps its data. For checking R8 on
        // the phone, and for 8.5's profiles.
        create("staging") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
        // The baseline profile plugin's two copies of release (8.5): the app that
        // profiles are recorded from, and the one that's benchmarked. The plugin
        // sets the rest. Named here only for the debug key: it would sign them
        // with the release key, and they run on an emulator, over debug builds.
        for (name in listOf("nonMinifiedRelease", "benchmarkRelease")) {
            create(name) {
                initWith(getByName("release"))
                signingConfig = signingConfigs.getByName("debug")
            }
        }
    }
}

// `./gradlew :androidApp:generateBaselineProfile` records the profiles into
// src/main/generated/baselineProfiles, which is committed. In main, so release
// and staging both carry them. 8.5's Notes explain.
baselineProfile {
    mergeIntoMain = true
    // R8 puts the startup profile's classes first in the DEX files.
    dexLayoutOptimization = true
}

// Settings' Open-source licences (8.6). The plugin reads every library's licence
// from its POM into res/raw/aboutlibraries.json. licences/ adds what a POM
// doesn't say: the icons, the list inside OkHttp, and texts that name their
// copyright holders.
aboutLibraries {
    offlineMode = true
    collect {
        configPath = file("licences")
    }
}

/**
 * Google's own libraries carry the notices of the code inside them as
 * third_party_licenses.json (names and byte ranges) and .txt. This gathers them
 * into res/raw/google_notices.json, in the shape of aboutlibraries.json.
 */
abstract class GoogleNotices : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val aars: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @TaskAction
    fun gather() {
        val texts = sortedMapOf<String, String>()
        val notices = sortedMapOf<String, MutableSet<String>>(String.CASE_INSENSITIVE_ORDER)
        for (aar in aars.files.filter { it.extension == "aar" }) {
            ZipFile(aar).use { zip ->
                val index = zip.getEntry("third_party_licenses.json") ?: return@use
                val all = zip.getInputStream(zip.getEntry("third_party_licenses.txt")).readBytes()
                val ranges = JsonSlurper().parse(zip.getInputStream(index)) as Map<*, *>
                for ((name, range) in ranges) {
                    val start = ((range as Map<*, *>)["start"] as Number).toInt()
                    val text = String(all, start, (range["length"] as Number).toInt(), Charsets.UTF_8).trim()
                    val hash = MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
                        .take(8).joinToString("") { "%02x".format(it) }
                    texts[hash] = text
                    notices.getOrPut(name as String) { sortedSetOf() } += hash
                }
            }
        }
        val json = mapOf(
            "libraries" to notices.map { (name, hashes) ->
                mapOf("uniqueId" to "google-notice:$name", "name" to name, "licenses" to hashes)
            },
            "licenses" to texts.mapValues { (hash, text) -> mapOf("hash" to hash, "name" to "Licence", "content" to text) },
        )
        output.file("raw/google_notices.json").get().asFile.apply { parentFile.mkdirs() }
            .writeText(JsonOutput.toJson(json))
    }
}

androidComponents {
    onVariants { variant ->
        val notices = tasks.register<GoogleNotices>("gather${variant.name.replaceFirstChar(Char::uppercase)}GoogleNotices") {
            aars.from(
                variant.runtimeConfiguration.incoming.artifactView {
                    attributes { attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, "aar") }
                    componentFilter { it is ModuleComponentIdentifier && it.group.startsWith("com.google.") }
                    lenient(true)
                }.files,
            )
        }
        variant.sources.res?.addGeneratedSourceDirectory(notices, GoogleNotices::output)
    }
}

// A release build stops here without the signing properties, rather than
// making an unsigned APK or signing with the debug key.
val checkReleaseSigning by tasks.registering {
    val missing = missingReleaseSigning
    doLast {
        if (missing.isNotEmpty()) {
            throw GradleException(
                "The release build needs its signing key. Set " + missing.joinToString() +
                    " in ~/.gradle/gradle.properties (or the BACKLOG_RELEASE_* environment " +
                    "variables). Task 8.4's Notes in docs/plan/phase-8-daily-use.md say how " +
                    "to make the keystore.",
            )
        }
    }
}
tasks.matching { it.name == "preReleaseBuild" }.configureEach { dependsOn(checkReleaseSigning) }

dependencies {
    implementation(project(":shared"))
    baselineProfile(project(":baselineprofile"))
    // Installs the APK's baseline profile where the app store doesn't: BackLog is sideloaded.
    implementation(libs.androidx.profileinstaller)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.kotlinx.serialization.core)
    implementation(libs.markdown.renderer.m3)
    implementation(libs.androidx.work.runtime)
    implementation(libs.play.services.code.scanner)
    implementation(libs.glance.appwidget)
    // Glance @Previews of the widgets (5.23): the annotation, and what Android Studio draws them with.
    implementation(libs.glance.preview)
    debugImplementation(libs.glance.appwidget.preview)
    constraints {
        implementation(libs.androidx.fragment) { because("play-services-base asks for 1.0.0; registerForActivityResult needs 1.3.0 or later") }
    }
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit4)

    // Instrumented tests run on an emulator only: connectedAndroidTest
    // uninstalls the app afterwards, and its database goes with it.
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.okhttp.mockwebserver)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
