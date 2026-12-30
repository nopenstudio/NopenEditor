plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val canonical = layout.buildDirectory.dir("canonical")
val canonicalMarker = canonical.get().file(".compiler-revision").asFile
val withCanonical = canonicalMarker.isFile
if (withCanonical) {
    check(canonicalMarker.readText().trim() == rootProject.file("scripts/nopenscript-revision").readText().trim())
    check(canonical.get().file(".sdk-revision").asFile.readText().trim() ==
        rootProject.file("scripts/nopenos-revision").readText().trim())
}

android {
    namespace = "studio.nopen.editor"
    compileSdk = 35

    defaultConfig {
        applicationId = "studio.nopen.editor"
        minSdk = 26
        targetSdk = 35
        versionCode = 11
        versionName = "0.5.2-alpha"
    }

    if (withCanonical) {
        sourceSets.named("main") {
            jniLibs.srcDir(canonical.map { it.dir("jniLibs") })
            assets.srcDir(canonical.map { it.dir("assets") })
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions.unitTests {
        isIncludeAndroidResources = true
        all { test ->
            test.systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
            val runtimePath = providers.environmentVariable("NOPEN_HOST_RUNTIME").orNull
            if (runtimePath == null) test.filter.excludeTestsMatching("*.NativeHostRuntimeTest")
            else {
                test.systemProperty("java.library.path", runtimePath)
                test.systemProperty("nopen.host.fixture", rootProject.file(".nopenscript/Runtime/fixtures/std_native.npm2"))
                test.systemProperty("nopen.host.sdk", rootProject.file("shared/src/main/cpp/nopenos/sdk"))
                providers.environmentVariable("NOPEN_HOST_DOTNET").orNull?.let { test.systemProperty("nopen.host.dotnet", it) }
                providers.environmentVariable("NOPEN_HOST_TOPLUYO").orNull?.let { test.systemProperty("nopen.host.topluyo", it) }
                providers.environmentVariable("NOPEN_HOST_CLI").orNull?.let { test.systemProperty("nopen.host.cli", it) }
            }
        }
    }

    lint {
        warningsAsErrors = true
        // The Gradle wrapper, targetSdk, and AndroidX versions are pinned for the API 35 toolchain.
        disable += setOf("AndroidGradlePluginVersion", "GradleDependency", "OldTargetApi")
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":shared"))
    implementation("androidx.activity:activity-ktx:1.10.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.15.1")
    testImplementation("org.json:json:20250107")
}
