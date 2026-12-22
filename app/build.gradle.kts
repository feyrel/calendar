import java.net.URI

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

// Resolve each Android version separately so Gradle does not select only the newest SDK.
val robolectricSdk34 by configurations.creating
val robolectricSdk35 by configurations.creating

val prepareRobolectricSdks = tasks.register<Copy>("prepareRobolectricSdks") {
    from(robolectricSdk34, robolectricSdk35)
    into(layout.buildDirectory.dir("robolectric-sdks"))
}

fun projectLink(property: String): String {
    val value = providers.gradleProperty(property).orNull?.trim().orEmpty()
    if (value.isEmpty()) return ""
    val uri = URI(value)
    require(uri.scheme == "https" && !uri.host.isNullOrBlank()) {
        "$property must be an HTTPS URL"
    }
    return uri.toASCIIString().trimEnd('/')
}

// Public PKCE client ID of the project's Dropbox app (no secret). Blank builds ask for a custom App key.
val dropboxAppKey: String = providers.gradleProperty("feyrelCalendar.dropboxAppKey").orNull?.trim().orEmpty().also {
    require(it.none(Char::isWhitespace) && !it.contains('"')) { "feyrelCalendar.dropboxAppKey must be a plain App key" }
}

android {
    namespace = "org.feyrel.calendar"
    compileSdk = 35

    defaultConfig {
        applicationId = "org.feyrel.calendar"
        minSdk = 26
        targetSdk = 35
        versionCode = 3
        versionName = "0.2.1"
        val repositoryUrl = projectLink("feyrelCalendar.repositoryUrl")
        val websiteUrl = projectLink("feyrelCalendar.websiteUrl")
        val donationUrl = projectLink("feyrelCalendar.donationUrl")
        buildConfigField("String", "PROJECT_REPOSITORY_URL", "\"$repositoryUrl\"")
        buildConfigField("String", "PROJECT_WEBSITE_URL", "\"$websiteUrl\"")
        buildConfigField("String", "PROJECT_DONATION_URL", "\"$donationUrl\"")
        buildConfigField("String", "DROPBOX_APP_KEY", "\"$dropboxAppKey\"")

        resourceConfigurations += listOf("en", "ru")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            isMinifyEnabled = false
            // Debuggable APKs are installed uncompiled (ART "run-from-apk") and stay slow until the JIT
            // warms up. Install this build like a regular app so ART compiles it with the bundled profiles.
            isDebuggable = false
            // BuildConfig.DEBUG follows isDebuggable, so development-only switches need their own flag.
            buildConfigField("boolean", "DEV_BUILD", "true")
            // A separate sign-in redirect lets debug and release builds sit side by side on one phone.
            manifestPlaceholders["oauthScheme"] = "feyrelcalendar-debug"
            buildConfigField("String", "OAUTH_REDIRECT_SCHEME", "\"feyrelcalendar-debug\"")
        }
        release {
            buildConfigField("boolean", "DEV_BUILD", "false")
            manifestPlaceholders["oauthScheme"] = "feyrelcalendar"
            buildConfigField("String", "OAUTH_REDIRECT_SCHEME", "\"feyrelcalendar\"")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    applicationVariants.all {
        if (buildType.name == "release") {
            outputs.all {
                val output = this as com.android.build.gradle.internal.api.BaseVariantOutputImpl
                output.outputFileName = "feyrel-calendar-${versionName}.apk"
            }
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

    composeCompiler {
        stabilityConfigurationFile = layout.projectDirectory.file("compose-stability.conf")
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.dependsOn(prepareRobolectricSdks)
                it.systemProperty("robolectric.offline", "true")
                it.systemProperty(
                    "robolectric.dependency.dir",
                    layout.buildDirectory.dir("robolectric-sdks").get().asFile.absolutePath,
                )
            }
        }
    }

    dependenciesInfo {
        // Exclude Google's encrypted dependency metadata block for F-Droid and reproducible builds.
        includeInApk = false
        includeInBundle = false
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/versions/**"
            excludes += "/org/bouncycastle/x509/**"
            excludes += "DebugProbesKt.bin"
            excludes += "kotlin/*.kotlin_builtins"
            excludes += "kotlin/**/*.kotlin_builtins"
            excludes += "kotlin-tooling-metadata.json"
            // The vault uses Argon2id. Picnic's precomputed cipher tables are unused.
            excludes += setOf("L1", "L3", "L5").map {
                "/org/bouncycastle/pqc/crypto/picnic/lowmc${it}.bin.properties"
            }
        }
    }
}

dependencies {
    implementation(project(":core-model"))
    implementation(project(":core-parser"))
    implementation(project(":core-crypto"))
    implementation(project(":core-sync"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.material3)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)

    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    robolectricSdk34("org.robolectric:android-all-instrumented:14-robolectric-10818077-i7")
    robolectricSdk35("org.robolectric:android-all-instrumented:15-robolectric-12650502-i7")
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
}
