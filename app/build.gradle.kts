import org.gradle.api.Project
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
    id("org.jetbrains.kotlinx.kover")
    id("pl.droidsonroids.pitest")
}

fun Project.gitOutput(vararg args: String): String? {
    return try {
        val process = providers.exec {
            commandLine("git", *args)
            workingDir(rootDir)
            isIgnoreExitValue = true
        }
        if (process.result.get().exitValue == 0) process.standardOutput.asText.get().trim().ifEmpty { null } else null
    } catch (_: Exception) {
        null
    }
}

val latestTagRef = project.gitOutput("describe", "--tags", "--abbrev=0")
val latestTagName = latestTagRef?.removePrefix("v")
val commitCount = project.gitOutput("rev-list", "--count", "HEAD")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
val commitsSinceTag = latestTagRef?.let { project.gitOutput("rev-list", "--count", "$it..HEAD")?.toIntOrNull() }

val derivedVersionName = when {
    latestTagName == null -> "0.0.0-dev"
    commitsSinceTag == null || commitsSinceTag == 0 -> latestTagName
    else -> "$latestTagName-dev.$commitsSinceTag"
}

android {
    namespace = "com.astrovm.gripmaxxer"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "com.astrovm.gripmaxxer"
        minSdk = 26
        targetSdk = 36
        versionCode = commitCount
        versionName = derivedVersionName

        // Phones are ARM. Skipping x86 drops about 40 MB of ML Kit native code.
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }

    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

kover {
    reports {
        filters {
            excludes {
                // Generated code: Room's DAO and database implementations, and BuildConfig.
                classes(
                    "com.astrovm.gripmaxxer.data.WorkoutDao_Impl*",
                    "com.astrovm.gripmaxxer.data.GripDatabase_Impl*",
                    "com.astrovm.gripmaxxer.BuildConfig",
                )
            }
        }
        variant("debug") {
            verify {
                rule {
                    minBound(100)
                }
            }
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)
    testImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-service:2.11.1")
    implementation("androidx.lifecycle:lifecycle-process:2.11.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.11.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.activity:activity-compose:1.13.1")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    implementation("androidx.datastore:datastore-preferences:1.3.0")
    implementation("androidx.room:room-runtime:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")

    implementation("androidx.camera:camera-core:1.7.0")
    implementation("androidx.camera:camera-camera2:1.7.0")
    implementation("androidx.camera:camera-lifecycle:1.7.0")

    implementation("com.google.mlkit:pose-detection:18.0.0-beta5")

    testImplementation("junit:junit:4.13.2")
    // Its Android runtimes are listed in robolectricRuntimes below; update them together.
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.test:core:1.7.0")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    // The Compose tests already run on it. Named here for its idle timeout, see IdleTimeout in the tests.
    testImplementation("androidx.test.espresso:espresso-core:3.7.0")
    testImplementation("io.mockk:mockk:1.14.13")
    pitest(project(":pitest-changed-lines"))
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

// GHSA-xxph-c9ww-hj94: guava before 33.7.2 is vulnerable. The tools around the app still pull
// older versions (Room's KSP processor 33.2.1, Android lint 33.4.0, Robolectric tests 33.6.0), so
// raise it in every configuration. Drop this once those tools ship guava 33.7.2 or newer.
configurations.matching { it.isCanBeResolved }.configureEach {
    dependencyConstraints.add(
        project.dependencies.constraints.create("com.google.guava:guava:33.7.2-jre") {
            because("GHSA-xxph-c9ww-hj94 is fixed in 33.7.2")
        },
    )
}

// Robolectric's Android 16 runtime reaches into JDK internals and loads native code.
// MockK attaches a Java agent to the test process.
val robolectricJvmArgs = listOf(
    "--add-opens=java.base/jdk.internal.access=ALL-UNNAMED",
    "--add-opens=java.base/java.io=ALL-UNNAMED",
    "--enable-native-access=ALL-UNNAMED",
    "-XX:+EnableDynamicAgentLoading",
)

// The Android runtime the tests run on, fetched by Gradle with its caches rather than by Robolectric
// as the tests run: the weekly mutation run starts 16 jobs at once, and Maven Central refused their
// downloads with HTTP 429. Add a level here when a test needs another SDK.
// Each Robolectric release pins its own runtimes, and Renovate cannot tell which. When an update of
// org.robolectric:robolectric changes one, every test fails with "no artifacts found for
// DependencyJar{org.robolectric:android-all-instrumented:<version>}": put that version here.
val robolectricRuntimes = files(
    listOf("16-robolectric-13921718-2-i7").map {
        configurations.detachedConfiguration(dependencies.create("org.robolectric:android-all-instrumented:$it")).apply { isTransitive = false }
    }
)
val robolectricDepsFile = layout.buildDirectory.file("robolectric-deps.properties")

// An object, not a script function: the configuration cache can't store a task that needs the script.
object RobolectricDependencies {
    fun write(file: File, paths: Map<String, String>) {
        val properties = Properties()
        paths.forEach { (coordinate, path) -> properties.setProperty(coordinate, path) }
        // Robolectric uses Properties.load(InputStream), which expects escaped ISO-8859-1.
        file.outputStream().use { properties.store(it, null) }
    }
}

// Where each runtime is, for Robolectric to read; one it isn't told of fails the tests, not fetched.
val robolectricDeps = tasks.register("robolectricDeps") {
    val runtimes = robolectricRuntimes
    val out = robolectricDepsFile
    inputs.files(runtimes)
    outputs.file(out)
    doLast {
        RobolectricDependencies.write(out.get().asFile, runtimes.files.associate {
            "org.robolectric:android-all-instrumented:${it.name.removePrefix("android-all-instrumented-").removeSuffix(".jar")}" to it.absolutePath
        })
    }
}

val checkRobolectricDeps = tasks.register("checkRobolectricDeps") {
    group = "verification"
    description = "Check that Robolectric can read runtime paths with backslashes and non-ASCII letters."
    doLast {
        val expected = mapOf(
            "org.robolectric:android-all-instrumented:windows" to """C:\Users\José\.gradle\runtime.jar""",
            "org.robolectric:android-all-instrumented:unix" to "/home/José/.gradle/runtime.jar",
        )
        val file = temporaryDir.resolve("robolectric-deps.properties")
        RobolectricDependencies.write(file, expected)
        val actual = Properties().apply { file.inputStream().use { load(it) } }
        check(actual == expected) { "Robolectric runtime paths did not round-trip: $actual" }
    }
}

tasks.withType<Test>().configureEach {
    dependsOn(robolectricDeps, checkRobolectricDeps)
    systemProperty("robolectric-deps.properties", robolectricDepsFile.get().asFile.path)
    jvmArgs(robolectricJvmArgs)
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

// Pull requests run these three parts as separate jobs.
tasks.register("ciTest") {
    group = "verification"
    description = "Tests and 100% line coverage."
    dependsOn(
        "testDebugUnitTest",
        ":pitest-changed-lines:test",
        "koverLogDebug",
        "koverXmlReportDebug",
        "koverVerifyDebug",
    )
}

tasks.register("ciDebug") {
    group = "verification"
    description = "Lint and the debug APK."
    dependsOn("lintDebug", "assembleDebug")
}

tasks.register("ciRelease") {
    group = "verification"
    description = "The release APK."
    dependsOn("assembleRelease")
}

// Keep local validation, CI and release builds on the same checks.
tasks.register("ci") {
    group = "verification"
    description = "Tests, 100% line coverage, lint, and debug and release APKs."
    dependsOn("ciTest", "ciDebug", "ciRelease")
}

tasks.named("check") {
    dependsOn("koverVerifyDebug")
}

// Mutation testing: scripts/mutants.py runs it on the lines a branch changed, or on one part of all
// of the app's code, through these properties. Only the unit tests, which run on Robolectric.
pitest {
    pitestVersion.set("1.30.1")
    targetClasses.set(providers.gradleProperty("mutateClasses").map { it.split(",") }.orElse(listOf("com.astrovm.gripmaxxer.*")))
    providers.gradleProperty("mutateTests").orNull?.let { targetTests.set(it.split(",")) }
    providers.gradleProperty("mutateLines").orNull?.let { features.set(listOf("+CHANGED(file[$it])")) }
    // Changed lines that give PIT nothing to change, like comments and imports, aren't a failure.
    failWhenNoMutations.set(false)
    threads.set(2)
    // A fresh test process takes some seconds to start Robolectric, more than PIT allows a test by default.
    timeoutConstInMillis.set(30_000)
    outputFormats.set(listOf("XML", "HTML"))
    timestampedReports.set(false)
    verbose.set(providers.gradleProperty("mutateVerbose").map { it.toBoolean() }.orElse(false))
    // Each mutant's classes are loaded again, and their adapters and stubs fill the JIT's small code
    // heap for them long before the Java heap fills, which PIT reports as a MEMORY_ERROR. One code
    // cache, unsplit, gives them the room.
    jvmArgs.set(robolectricJvmArgs + listOf("-Xmx3g", "-XX:-SegmentedCodeCache", "-XX:ReservedCodeCacheSize=512m", "-Drobolectric-deps.properties=" + robolectricDepsFile.get().asFile.path))
}

// After the plugin's own setup, which gives the tests only what they compile against.
afterEvaluate {
    tasks.withType<pl.droidsonroids.gradle.pitest.PitestTask>().configureEach {
        providers.gradleProperty("mutateLines").orNull?.let {
            inputs.file(it).withPathSensitivity(PathSensitivity.NONE)
        }
        dependsOn(robolectricDeps)
        // What the unit tests run with, like the app's resources, which Robolectric reads. The app's own
        // classes come from the folders PIT mutates, not the jar the tests get, or PIT finds nothing to mutate.
        additionalClasspath.setFrom(
            mutableCodePaths,
            tasks.named<Test>("testDebugUnitTest").map { test -> test.classpath.filter { "runtime_app_classes_jar" !in it.path } },
        )
    }
}

// The plugin adds the old libraries Android once shipped, for tests run against android.jar. Ours run on
// Robolectric with the classpath above, so they're never used, and they set off security alerts.
configurations.matching { it.name == "pitestTestCompile" }.configureEach { withDependencies { clear() } }
