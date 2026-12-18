import java.net.URI
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Configuration is compiled into the APK. OAuth secrets belong only in Android Keystore.
val localSettings = Properties().apply {
    val source = rootProject.file("ambar.local.properties")
    if (source.isFile) source.reader(Charsets.UTF_8).use { load(it) }
}

fun readSetting(key: String): String {
    val fullName = "AMBAR_" + key
    val value = providers.environmentVariable(fullName).orNull?.trim()
        ?: localSettings.getProperty(fullName, "").trim()
    if (value.isEmpty()) return ""
    val valid = when {
        key == "HA_URL" || key == "DOT_URL" -> {
            val uri = runCatching { URI(value) }.getOrNull()
            uri != null && uri.scheme == "https" && !uri.host.isNullOrEmpty() &&
                uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null &&
                (uri.port == -1 || uri.port in 1..65535) &&
                if (key == "HA_URL") uri.rawPath in listOf("", "/")
                else uri.rawPath in listOf("/dots", "/dots/")
        }
        key == "DASHBOARD_PATH" -> Regex("""/[a-zA-Z0-9_-]+(?:/[a-zA-Z0-9_-]+)*/?""").matches(value)
        key.endsWith("_ENTITY") -> Regex("""[a-z][a-z0-9_]*\.[a-z0-9_]+""").matches(value)
        key == "ENERGY_ATTRIBUTE" -> Regex("[a-zA-Z0-9_]+").matches(value)
        key.endsWith("_LABEL") -> value.length <= 24 && value.all {
            it.isLetterOrDigit() || it in " _-"
        }
        else -> false
    }
    require(valid) { "Valor no válido en " + fullName + ". Consulta el README." }
    return value.trimEnd('/')
}

val publicFields = listOf(
    "HA_URL", "DASHBOARD_PATH", "DOT_URL", "TEMPERATURE_ENTITY", "POWER_ENTITY",
    "ENERGY_ENTITY", "ENERGY_ATTRIBUTE", "COUNTER_ENTITY", "COUNTER_LABEL",
    "VACUUM_ENTITY", "VACUUM_LABEL", "WEATHER_ENTITY", "ISSUES_ENTITY", "ISSUES_LABEL"
).associateWith(::readSetting)

android {
    namespace = "dev.ambar.widgets"
    compileSdk = 37
    buildToolsVersion = "37.0.0"
    defaultConfig {
        publicFields.forEach { (key, value) ->
            buildConfigField("String", key, "\"" + value + "\"")
        }
        applicationId = "dev.ambar.widgets"
        minSdk = 31
        targetSdk = 37
        versionCode = 2
        versionName = "1.0.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.06.01"))
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core:1.7.8")
    implementation("androidx.glance:glance-appwidget:1.2.0")
    implementation("androidx.work:work-runtime-ktx:2.11.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.10.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
}
