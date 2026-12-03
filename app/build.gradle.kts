plugins { id("com.android.application") }
android {
    namespace = "baby.silly.server"
    compileSdk = 36
    buildToolsVersion = "36.0.0"
    ndkVersion = "28.2.13676358"
    signingConfigs.getByName("debug") {
        System.getenv("ANDROID_USER_HOME")?.let { storeFile = file("$it/debug.keystore") }
    }
    defaultConfig {
        applicationId = "baby.silly.server"
        minSdk = 31
        targetSdk = 36
        versionCode = 8
        versionName = "3.0.0"
        ndk { abiFilters += "arm64-v8a" }
    }
    packaging.jniLibs {
        useLegacyPackaging = true
        keepDebugSymbols += "**/libcloudflared.so"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
tasks.named("preBuild") {
    doFirst {
        for (name in listOf("libcloudflared.so", "libsilly_server.so")) {
            check(file("src/main/jniLibs/arm64-v8a/$name").isFile) { "Execute os scripts de compilação nativa: $name" }
        }
    }
}
