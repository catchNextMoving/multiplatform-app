import java.net.URI

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

val apiBaseUrl = providers.gradleProperty("cannect.apiBaseUrl").getOrElse("https://catchnexttrading.com").trimEnd('/')
val apiOrigin = try { URI(apiBaseUrl) } catch (_: Exception) { throw GradleException("cannect.apiBaseUrl must be a valid HTTPS origin, or http://10.0.2.2:<port> for debug fixtures.") }
require(!apiOrigin.host.isNullOrBlank() && apiOrigin.userInfo == null && apiOrigin.rawQuery == null && apiOrigin.rawFragment == null && apiOrigin.rawPath.isNullOrEmpty()) {
    "cannect.apiBaseUrl must contain only scheme, host and optional port; credentials, paths, query strings and fragments are not allowed."
}
require(apiOrigin.port == -1 || apiOrigin.port in 1..65535) { "cannect.apiBaseUrl contains an invalid port." }
require(apiOrigin.scheme == "https" || (apiOrigin.scheme == "http" && apiOrigin.host == "10.0.2.2" && apiOrigin.port in 1..65535)) {
    "cannect.apiBaseUrl requires HTTPS. Only debug emulator fixtures may use http://10.0.2.2:<port>."
}

val signingVariables = listOf("CANNECT_KEYSTORE_PATH", "CANNECT_KEYSTORE_PASSWORD", "CANNECT_KEY_ALIAS", "CANNECT_KEY_PASSWORD")
val signingValues = signingVariables.associateWith { providers.environmentVariable(it).orNull?.takeIf(String::isNotBlank) }
val hasReleaseSigning = signingValues.values.all { it != null }
require(hasReleaseSigning || signingValues.values.all { it == null }) { "Set all four CANNECT_KEYSTORE_PATH/PASSWORD and CANNECT_KEY_ALIAS/PASSWORD variables, or leave all unset for an unsigned release bundle." }

android {
    namespace = "com.wcwdfu.cannect"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.wcwdfu.cannect"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = 1
        versionName = "0.1.0"
        buildConfigField("String", "API_BASE_URL", "\"$apiBaseUrl\"")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    if (hasReleaseSigning) signingConfigs.create("release") {
        storeFile = file(signingValues.getValue("CANNECT_KEYSTORE_PATH")!!)
        require(storeFile!!.isFile) { "CANNECT_KEYSTORE_PATH must point to an existing keystore file." }
        storePassword = signingValues.getValue("CANNECT_KEYSTORE_PASSWORD")
        keyAlias = signingValues.getValue("CANNECT_KEY_ALIAS")
        keyPassword = signingValues.getValue("CANNECT_KEY_PASSWORD")
    }

    buildTypes {
        create("fixture") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".fixture"
            matchingFallbacks += "debug"
            signingConfig = signingConfigs.getByName("debug")
            buildConfigField("String", "API_BASE_URL", "\"http://10.0.2.2:18080\"")
        }
        release {
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.findByName("release")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
}

val validateReleaseApiOrigin = tasks.register("validateReleaseApiOrigin") {
    group = "verification"
    description = "Rejects non-HTTPS API origins before any release artifact is built."
    doLast { require(apiOrigin.scheme == "https") { "Release builds require an HTTPS cannect.apiBaseUrl. Remove the emulator fixture override." } }
}

tasks.configureEach {
    if (name != "validateReleaseApiOrigin" && name.contains("Release")) dependsOn(validateReleaseApiOrigin)
}

dependencies {
    implementation(project(":composeApp"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.coroutines.core)
    implementation(libs.ktor.core)
}
