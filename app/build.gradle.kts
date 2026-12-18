import java.net.URI
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Push notifications (FCM) need app/google-services.json from the Firebase project the server's
// FIREBASE_SERVICE_ACCOUNT_BASE64 belongs to. Without it the app builds and runs, just without push.
// Variants whose application id isn't registered in the file (e.g. .debug) build without push
// instead of failing.
val googleServicesFile = file("google-services.json")
val firebasePackages: Set<String> =
    if (googleServicesFile.exists()) Regex("\"package_name\"\\s*:\\s*\"([^\"]+)\"").findAll(googleServicesFile.readText()).map { it.groupValues[1] }.toSet()
    else emptySet()
if (firebasePackages.isNotEmpty()) {
    apply(plugin = "com.google.gms.google-services")
} else {
    logger.warn("aqstr: app/google-services.json not found, building without push notifications")
}

val baseUrl = (project.findProperty("aqstr.baseUrl") as String? ?: "https://aqstr.com").trimEnd('/')

// Release signing comes from android/keystore.properties (gitignored). Without it, release builds
// are left unsigned unless -Paqstr.allowDebugSigning=true is passed (local testing only).
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "com.aqstr.app"
    compileSdk = 36

    defaultConfig {
        // Same id as the Expo app (1.0.x) so this installs as an update
        applicationId = "com.aqstr.app"
        minSdk = 26
        targetSdk = 36
        // versionCode = major * 10000 + minor * 100 + patch, always above the Expo builds
        versionCode = 20000
        versionName = "2.0.0"

        buildConfigField("String", "BASE_URL", "\"$baseUrl\"")
        manifestPlaceholders["appHost"] = URI(baseUrl).host
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (keystoreProps.isNotEmpty()) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Never ship a debug-signed release by accident: opt in with -Paqstr.allowDebugSigning=true
            signingConfig = signingConfigs.findByName("release")
                ?: if (project.findProperty("aqstr.allowDebugSigning") == "true") signingConfigs.getByName("debug") else null
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        buildConfig = true
        viewBinding = true
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

kotlin {
    jvmToolchain(17)
}

if (firebasePackages.isNotEmpty()) {
    androidComponents {
        onVariants { variant ->
            val id = variant.applicationId.get()
            if (id !in firebasePackages) {
                logger.warn("aqstr: $id is not in google-services.json, ${variant.name} builds without push notifications")
                val task = "process${variant.name.replaceFirstChar { it.uppercase() }}GoogleServices"
                tasks.matching { it.name == task }.configureEach { enabled = false }
            }
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.2")
    implementation("androidx.webkit:webkit:1.14.0")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("com.google.android.material:material:1.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    // Push notifications for new tasks (sent to eligible users' devices)
    implementation(platform("com.google.firebase:firebase-bom:35.3.0"))
    implementation("com.google.firebase:firebase-messaging")
    // BIP-340 verification of signatures returned by the signer app (no signing in-app)
    implementation("fr.acinq.secp256k1:secp256k1-kmp-jni-android:0.18.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
    testImplementation("fr.acinq.secp256k1:secp256k1-kmp-jni-jvm:0.18.0")
}
