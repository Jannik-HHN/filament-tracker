import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val appId = "de.respool"

// JVM tests and lint work in a checkout without deployment configuration.
if (file("src/main/assets/cloud.json").isFile && file("google-services.json").isFile) {
    apply(plugin = "com.google.gms.google-services")
} else {
    val requireServerConfig = tasks.register("requireServerConfig") {
        doLast {
            error("ReSpool requires app/src/main/assets/cloud.json and app/google-services.json for de.respool. See docs/server/manuell.md § 13.")
        }
    }
    androidComponents.onVariants { variant ->
        val suffix = variant.name.replaceFirstChar { it.uppercase() }
        tasks.matching { it.name == "package$suffix" || it.name == "package${suffix}Bundle" }
            .configureEach { dependsOn(requireServerConfig) }
    }
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

android {
    namespace = appId
    compileSdk = 35

    defaultConfig {
        applicationId = appId
        minSdk = 26
        targetSdk = 35
        versionCode = 4
        versionName = "0.4.0"
        manifestPlaceholders["appAuthRedirectScheme"] = appId
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

dependencies {
    implementation(project(":shared"))
    implementation("com.google.firebase:firebase-messaging:25.1.3")
    implementation("net.openid:appauth:0.11.1")
    implementation("aws.smithy.kotlin:aws-signing-default:1.4.7")
    implementation("aws.smithy.kotlin:aws-signing-common:1.4.7")
    implementation("aws.smithy.kotlin:http:1.4.7")
    implementation("aws.smithy.kotlin:aws-credentials:1.4.7")
    implementation(platform("androidx.compose:compose-bom:2026.06.01"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.material3:material3")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.code.gson:gson:2.12.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.7.0")
    testImplementation("androidx.compose.ui:ui-test-junit4")
}
