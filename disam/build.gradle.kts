plugins {
    id("com.android.application") version "8.11.1"
    id("org.jetbrains.kotlin.android") version "2.1.20"
}

// The proprietary SDK is a local input. Never copy the QPlay repository into the APK.
val sdkApp = file(providers.environmentVariable("QPLAY_HOME").orElse("../../QPlay").get())
    .resolve("source/app")
val stub = sdkApp.resolve("stubs/icar-sdk-stubs.jar")
val sdkDex = sdkApp.resolve("libs/icar-sdk.dex")
val generated = layout.buildDirectory.dir("generated/disam")
val prepareInputs by tasks.registering(Sync::class) {
    into(generated)
    from("../shared/src/main/java") {
        include("com/shilapi/xcertplay/hud/BydHudPayload.kt", "com/shilapi/xcertplay/hud/BydHudProtocol.kt",
            "com/shilapi/xcertplay/hud/BydManeuverCodes.kt")
        into("java")
    }
    from("../shared/src/main/assets") {
        include("byd-hud-icons/**")
        into("assets")
    }
    from(sdkApp.resolve("src/main/assets")) {
        include("ccd.data")
        into("assets")
    }
    from(sdkApp.resolve("src/main/jniLibs")) {
        include("*/libovmsink.so", "*/libusbio.so", "*/libusb1.0.so")
        into("jniLibs")
    }
    doFirst {
        for (f in listOf(stub, sdkDex, sdkApp.resolve("src/main/assets/ccd.data"))) {
            require(f.isFile) { "Missing ICCOA input $f. Set QPLAY_HOME to your local QPlay checkout." }
        }
    }
}

android {
    namespace = "com.disam.app"
    compileSdk = 36
    buildFeatures.buildConfig = true
    defaultConfig {
        applicationId = "com.disam.app"
        minSdk = 26
        targetSdk = 33
        versionCode = 3
        versionName = "0.1.2"
    }
    sourceSets.getByName("main") {
        java.srcDir(generated.map { it.dir("java") })
        assets.srcDir(generated.map { it.dir("assets") })
        jniLibs.srcDir(generated.map { it.dir("jniLibs") })
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    // Keep Room, the SDK entry points and its service names intact.
    buildTypes.all { isMinifyEnabled = false }
    buildTypes.getByName("release") {
        isDebuggable = false
        // Sign once, after the SDK DEX is present and the complete ZIP is aligned.
        signingConfig = null
    }
    // Keep the vendor input byte-identical until the known-ELF check in package_sdk.py.
    packaging.jniLibs.keepDebugSymbols += "**/*.so"
    packaging.jniLibs.useLegacyPackaging = true
    androidResources.additionalParameters += listOf("--stable-ids", file("sdk-resources.txt").absolutePath)
    testOptions.unitTests.isIncludeAndroidResources = true
}

kotlin.compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_1_8)
tasks.named("preBuild") { dependsOn(prepareInputs) }

// The bundled SDK supplies this Guava interface. Keep it on the host test classpath only.
configurations.matching { it.name == "releaseRuntimeClasspath" }.configureEach {
    exclude(group = "com.google.guava", module = "listenablefuture")
}

dependencies {
    compileOnly(files(stub))
    implementation("androidx.room:room-runtime:2.4.3")
    implementation("androidx.core:core:1.12.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.17")
    testImplementation(files(stub))
}

// assembleRelease produces an unsigned host. disamApk builds the complete, signed artifact.
val releaseSigningDirectory = providers.environmentVariable("DISAM_SIGNING_DIR")
tasks.register<Exec>("disamApk") {
    dependsOn("assembleRelease")
    environment("DISAM_SIGNING_DIR", releaseSigningDirectory.orElse("").get())
    commandLine("python3", "-B", "package_sdk.py", sdkDex.absolutePath,
        android.sdkDirectory.absolutePath, android.buildToolsVersion, android.defaultConfig.versionName)
}
