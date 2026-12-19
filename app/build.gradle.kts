import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
}

// The release signing key lives outside the repository and is never committed.
val signingFile = File("${System.getProperty("user.home")}/.config/onlyboosts-app/signing.properties")
val signingProps = Properties().apply {
    if (signingFile.isFile) signingFile.inputStream().use { load(it) }
}

android {
    namespace = "social.onlyboosts.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "social.onlyboosts.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 16
        versionName = "1.0.0-rc16"
    }

    signingConfigs {
        if (signingProps.containsKey("storeFile")) {
            create("release") {
                storeFile = File(signingProps.getProperty("storeFile"))
                storePassword = signingProps.getProperty("storePassword")
                keyAlias = signingProps.getProperty("keyAlias")
                keyPassword = signingProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // For You from a preview of the site, for checking an API change before it reaches production:
            // ./gradlew assembleDebug -PobRecommendOrigin=https://<branch>.onlyboosts.pages.dev
            val recommendOrigin = (project.findProperty("obRecommendOrigin") as String?) ?: "https://onlyboosts.social"
            require(Regex("""https://[a-z0-9.-]+""").matches(recommendOrigin)) { "obRecommendOrigin must be an https origin" }
            buildConfigField("String", "RECOMMEND_ORIGIN", "\"$recommendOrigin\"")
            // Debug builds install beside a future release build and never replace it.
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            resValue("string", "app_name", "OB Radio Dev")
        }
        release {
            buildConfigField("String", "RECOMMEND_ORIGIN", "\"https://onlyboosts.social\"")
            resValue("string", "app_name", "OB Radio")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
        resValues = true
    }

    lint {
        abortOnError = true
    }
}

dependencies {
    val composeBom = platform(libs.androidx.compose.bom)
    implementation(composeBom)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls) // a few chart entries are live-event streams
    implementation(libs.media3.session)
    implementation(libs.coil.compose)
    implementation(libs.androidx.palette)
    implementation(libs.coil.network.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.guava)

    implementation(libs.okhttp)
    implementation(libs.secp256k1.android)
    implementation(libs.zxing.core)                 // the QR for paying a split from another wallet
    implementation(libs.play.services.code.scanner) // scanning a wallet connection code, no camera permission
    implementation(libs.androidx.fragment)          // the scanner pulls an old Fragment; activity results need 1.3+

    testImplementation(libs.junit)
    testImplementation(libs.secp256k1.jvm)
    testImplementation(libs.kotlinx.coroutines.test)
}
