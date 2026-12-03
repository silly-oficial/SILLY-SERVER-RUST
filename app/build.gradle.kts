plugins { id("com.android.application") }
val selectedAbi = providers.gradleProperty("sillyAbi").orElse("arm64-v8a").get()
check(selectedAbi in setOf("arm64-v8a", "x86_64"))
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
        versionCode = 12
        versionName = "3.0.4"
        ndk { abiFilters += selectedAbi }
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
            check(file("src/main/jniLibs/$selectedAbi/$name").isFile) { "Execute os scripts de compilação nativa: $name" }
        }
    }
}
