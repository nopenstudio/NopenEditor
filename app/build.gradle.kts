plugins {
    id("com.android.application") version "8.9.3"
    id("org.jetbrains.kotlin.android") version "2.1.21"
}

val runtimeRevision = file("src/main/cpp/upstream/.nopen-revision")
val withRuntime = runtimeRevision.isFile
if (withRuntime) {
    check(runtimeRevision.readText().trim() == "e6debc04ef219151ae88dc354b854883bf48b2a9") {
        "Unexpected Nopen Runtime. Re-sync the v1.0.0 sources."
    }
}

android {
    namespace = "studio.nopen.editor"
    compileSdk = 35

    defaultConfig {
        applicationId = "studio.nopen.editor"
        minSdk = 26
        targetSdk = 35
        versionCode = 3
        versionName = "0.2.0"
        if (withRuntime) {
            ndk { abiFilters += setOf("arm64-v8a", "x86_64") }
            externalNativeBuild.cmake {
                targets += setOf("nopen_jni", "nopen_runtime")
                arguments += "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON"
            }
        }
    }

    if (withRuntime) {
        ndkVersion = "27.2.12479018"
        externalNativeBuild.cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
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
            else test.systemProperty("java.library.path", runtimePath)
        }
    }

    lint {
        warningsAsErrors = true
        // The Gradle wrapper and AndroidX versions are pinned for the API 35 toolchain.
        disable += setOf("AndroidGradlePluginVersion", "GradleDependency")
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation("androidx.activity:activity-ktx:1.10.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.15.1")
    testImplementation("org.json:json:20250107")
}
