plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "baby.silly.server"
    compileSdk = 36
    buildToolsVersion = "36.0.0"
    signingConfigs.getByName("debug") {
        System.getenv("ANDROID_USER_HOME")?.let { storeFile = file("$it/debug.keystore") }
    }
    defaultConfig {
        applicationId = "baby.silly.server"
        minSdk = 31
        targetSdk = 36
        versionCode = 7
        versionName = "2.3.0"
        ndk { abiFilters += "arm64-v8a" }
    }
    buildFeatures { compose = true }
    packaging.jniLibs {
        useLegacyPackaging = true
        keepDebugSymbols += "**/libcloudflared.so"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.06.00"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core:1.7.8")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.1")
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    testImplementation("junit:junit:4.13.2")
}

tasks.named("preBuild") {
    doFirst {
        check(file("src/main/jniLibs/arm64-v8a/libcloudflared.so").isFile) {
            "Compile o executável Android ARM64 com scripts/build-cloudflared.sh antes do Gradle."
        }
    }
}
