plugins {
    id("com.android.application") version "8.9.2"
}

dependencies {
    compileOnly("androidx.annotation:annotation:1.8.1")
    implementation("androidx.exifinterface:exifinterface:1.4.2")
}

// Kenny builds only the armeabi-v7a APK.
val androidAbis = listOf("armeabi-v7a")
val minimumAndroidApi = 26
val compileAndroidApi = 35
val androidNdkVersion = "27.3.13750724"
val rustLibraries = layout.buildDirectory.dir("generated/rustJniLibs/armeabi-v7a")

// Fixed debug signing so every CI build can upgrade-install over the last.
// Public debug key only, never for release. Decoded at script top level so
// `layout` unambiguously refers to the project layout.
val debugKeystore = layout.buildDirectory.file("kenny-debug.p12").get().asFile.apply {
    parentFile.mkdirs()
    writeBytes(
        java.util.Base64.getMimeDecoder().decode(
            layout.projectDirectory.file("kenny-debug.keystore.b64").asFile.readText()
        )
    )
}

android {
    namespace = "com.kenny.altvos"
    compileSdk = compileAndroidApi
    ndkVersion = androidNdkVersion

    defaultConfig {
        applicationId = "com.kenny.altvos"
        minSdk = minimumAndroidApi
        targetSdk = 35
        versionCode = 7
        versionName = "0.4.3"
    }

    signingConfigs {
        create("kennyDebug") {
            storeFile = debugKeystore
            // The decoded keystore is PKCS12 (keytool default since JDK 9);
            // AGP's debug config defaults to JKS, so state the type or
            // validateSigningDebug rejects the store.
            storeType = "PKCS12"
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("kennyDebug")
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            include(*androidAbis.toTypedArray())
            isUniversalApk = false
        }
    }

    sourceSets.named("main") {
        jniLibs.srcDir(rustLibraries)
    }

    applicationVariants.all {
        outputs.all {
            val apk = this as com.android.build.gradle.internal.api.BaseVariantOutputImpl
            val architecture = apk.getFilter(com.android.build.OutputFile.ABI) ?: "armeabi-v7a"
            val suffix = if (buildType.name == "release") "-unsigned" else ""
            apk.outputFileName = "altvOS-${architecture}-${versionName}-${buildType.name}${suffix}.apk"
        }
    }
}

val buildRust by tasks.registering(Exec::class) {
    workingDir = rootProject.projectDir
    inputs.files(rootProject.files("Cargo.toml", "Cargo.lock", "build.rs", "src", "ui", "vendor/i-slint-backend-android-activity", "vendor/i-slint-renderer-skia"))
    inputs.property("abis", androidAbis)
    inputs.property("api", minimumAndroidApi)
    inputs.property("compileApi", compileAndroidApi)
    inputs.property("ndk", androidNdkVersion)
    outputs.dir(rustLibraries)

    doFirst {
        val sdk = android.sdkDirectory
        val ndk = android.ndkDirectory
        environment("ANDROID_HOME", sdk.absolutePath)
        environment("ANDROID_NDK_HOME", ndk.absolutePath)
        environment("ANDROID_NDK", ndk.absolutePath)
        // cargo-ndk's ANDROID_PLATFORM is the minimum API. Slint's Java build uses the compile SDK.
        environment("ANDROID_JAR", sdk.resolve("platforms/android-${compileAndroidApi}/android.jar").absolutePath)
    }

    val targets = androidAbis.flatMap { listOf("-t", it) }
    commandLine(
        listOf("cargo", "ndk", "--platform", minimumAndroidApi.toString()) + targets +
            listOf("-o", rustLibraries.get().asFile.absolutePath, "build", "--release", "--locked")
    )
}

tasks.named("preBuild") {
    dependsOn(buildRust)
}
