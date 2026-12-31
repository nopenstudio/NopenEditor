plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

val runtimeRevision = file("src/main/cpp/upstream/.nopen-revision")
val expectedRevision = rootProject.file("scripts/nopenscript-revision").readText().trim()
val withRuntime = runtimeRevision.isFile
if (withRuntime) {
    check(runtimeRevision.readText().trim() == expectedRevision) {
        "Unexpected Nopen Runtime. Re-sync the pinned NopenScript sources."
    }
    check(file("src/main/cpp/nopenos/.nopen-revision").takeIf { it.isFile }?.readText()?.trim() ==
        rootProject.file("scripts/nopenos-revision").readText().trim()) {
        "Unexpected NopenOS API sources. Run scripts/sync-runtime.sh."
    }
}

android {
    namespace = "studio.nopen.shared"
    compileSdk = 35
    defaultConfig {
        minSdk = 26
        if (withRuntime) {
            ndk { abiFilters += setOf("arm64-v8a", "x86_64") }
            externalNativeBuild.cmake {
                targets += setOf("nopen_jni", "nopen_runtime")
                arguments += "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON"
            }
        }
    }
    if (withRuntime) {
        ndkVersion = providers.gradleProperty("nopen.ndkVersion").orElse("27.2.12479018").get()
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
        all { it.systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2") }
    }
    lint {
        warningsAsErrors = true
        disable += setOf("AndroidGradlePluginVersion", "GradleDependency")
    }
}

kotlin { jvmToolchain(17) }

dependencies {
    implementation("androidx.activity:activity-ktx:1.10.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.15.1")
}

val collectFreeTypeNotice by tasks.registering(Copy::class) {
    from(rootProject.file(".android-ui/freetype/docs/FTL.TXT"))
    into(layout.buildDirectory.dir("generated/android-ui-notices/licenses"))
    rename { "FreeType.txt" }
}
android.sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/android-ui-notices"))
tasks.named("preBuild") { dependsOn(collectFreeTypeNotice) }
