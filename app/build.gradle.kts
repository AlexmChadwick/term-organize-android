import com.android.build.api.variant.HasHostTestsBuilder
import com.android.build.api.variant.HostTestBuilder
import com.android.tools.build.bundletool.commands.ValidateBundleCommand

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

// Keep the disposable signing check separate from real release artifacts.
if (providers.gradleProperty("releaseSmokeTest").isPresent) {
    layout.buildDirectory.set(layout.projectDirectory.dir("build/signing-test"))
}

val signingEnvironment = listOf(
    "ANDROID_KEYSTORE_PATH", "ANDROID_KEYSTORE_PASSWORD", "ANDROID_KEY_ALIAS", "ANDROID_KEY_PASSWORD",
).associateWith { providers.environmentVariable(it).orNull }

android {
    namespace = "app.termorganize"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "app.termorganize"
        minSdk = 26
        targetSdk = 36
        versionCode = 3
        versionName = "1.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables.useSupportLibrary = true
    }

    // Unsigned builds are useful for contributors and F-Droid. Never fall back to the debug key.
    val releaseSigning = if (signingEnvironment.values.any { it != null } ||
        providers.gradleProperty("requireReleaseSigning").isPresent
    ) {
        val missing = signingEnvironment.filterValues { it.isNullOrBlank() }.keys
        require(missing.isEmpty()) { "Missing release signing variables: ${missing.joinToString()}" }
        val keystore = File(signingEnvironment.getValue("ANDROID_KEYSTORE_PATH")!!)
        require(keystore.isAbsolute && keystore.isFile && keystore.canRead()) {
            "ANDROID_KEYSTORE_PATH must be an absolute path to a readable PKCS12 file"
        }
        signingConfigs.create("release") {
            storeFile = keystore
            storeType = "PKCS12"
            storePassword = signingEnvironment.getValue("ANDROID_KEYSTORE_PASSWORD")
            keyAlias = signingEnvironment.getValue("ANDROID_KEY_ALIAS")
            keyPassword = signingEnvironment.getValue("ANDROID_KEY_PASSWORD")
        }
    } else null

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = releaseSigning
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            // Preserve dependency notices alongside the offline copies in assets/legal.
            merges += setOf(
                "META-INF/AL2.0", "META-INF/LGPL2.1", "META-INF/LICENSE.md",
                "META-INF/LICENSE-notice.md", "META-INF/NOTICE.txt",
            )
        }
    }

    sourceSets {
        getByName("test") {
            assets.srcDir("src/main/assets")
            java.srcDir("src/testSupport/java")
        }
        getByName("androidTest") {
            java.srcDir("src/testSupport/java")
        }
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.isReturnDefaultValues = true
    }

    lint {
        abortOnError = true
        warningsAsErrors = false
        checkReleaseBuilds = true
        disable += setOf("ObsoleteLintCustomCheck", "GradleDependency", "AndroidGradlePluginVersion")
    }
}

tasks.withType<Test>().configureEach {
    providers.systemProperty("termorganize.screenshot.dir").orNull?.let {
        systemProperty("termorganize.screenshot.dir", it)
    }
}

tasks.register("validateReleaseBundle") {
    dependsOn("bundleRelease")
    val bundle = layout.buildDirectory.file("outputs/bundle/release/app-release.aab")
    inputs.file(bundle)
    doLast {
        // Use the bundletool version already on the Android Gradle plugin classpath.
        ValidateBundleCommand.builder().setBundlePath(bundle.get().asFile.toPath()).build().execute()
    }
}

tasks.register("prepareDebugUnitTests") {
    val debugUnitTests = provider { tasks.named<Test>("testDebugUnitTest").get() }
    dependsOn(debugUnitTests.map { it.taskDependencies.getDependencies(it) })
    doLast {
        // Resolve test runtime artifacts before CI enters the network namespace.
        debugUnitTests.get().inputs.files.files
    }
}

androidComponents {
    beforeVariants(selector().withBuildType("release")) { builder ->
        // Release unit tests stay off. Robolectric resolves activities from the
        // release-manifest resource APK, and ui-test-manifest is debugImplementation,
        // so ComponentActivity is missing. Release unit tests do not run R8 anyway.
        // https://github.com/robolectric/robolectric/pull/4736
        // https://developer.android.com/develop/ui/compose/testing#setup
        // https://github.com/android/compose-samples/issues/969
        (builder as HasHostTestsBuilder).hostTests.getValue(HostTestBuilder.UNIT_TEST_TYPE).enable = false
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.08.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.3")
    implementation("androidx.navigation:navigation-compose:2.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.material3:material3-window-size-class")
    implementation("androidx.compose.material3:material3-adaptive-navigation-suite:1.4.0")
    implementation("androidx.datastore:datastore-preferences:1.1.7")
    implementation("androidx.room:room-runtime:2.8.0")
    implementation("androidx.room:room-ktx:2.8.0")
    ksp("androidx.room:room-compiler:2.8.0")
    implementation("androidx.work:work-runtime-ktx:2.10.3")
    implementation("androidx.glance:glance-appwidget:1.1.1")
    implementation("androidx.glance:glance-material3:1.1.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("io.ktor:ktor-client-okhttp:3.2.3")
    implementation("io.ktor:ktor-client-content-negotiation:3.2.3")
    implementation("io.ktor:ktor-serialization-kotlinx-json:3.2.3")
    implementation("androidx.appsearch:appsearch:1.1.0")
    implementation("androidx.appsearch:appsearch-local-storage:1.1.0")
    implementation("androidx.appsearch:appsearch-platform-storage:1.1.0")

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
    testImplementation("org.robolectric:robolectric:4.15.1")
    testImplementation("androidx.test:core:1.7.0")
    testImplementation("androidx.compose.ui:ui-test-junit4")

    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:core:1.7.0")
    androidTestImplementation("androidx.test:rules:1.7.0")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
}
