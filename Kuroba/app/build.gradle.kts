import com.android.build.gradle.internal.api.BaseVariantOutputImpl
import com.github.k1rakishou.buildsrc.FreeCompilerArgs
import java.io.FileInputStream
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.parcelize")
    id("com.google.devtools.ksp")
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.detekt)
}

enum class KurobaBuildType {
    Stable,
    Beta,
    Dev;

    companion object {
        fun fromRaw(value: Int?): KurobaBuildType? {
            return when (value) {
                0 -> Stable
                1 -> Beta
                2 -> Dev
                else -> Dev
            }
        }
    }
}

val gitHashProvider = providers.exec {
    commandLine("git", "rev-parse", "HEAD")
}.standardOutput.asText.map { it.trim() }

android {
    namespace = "com.github.k1rakishou.chan"
    compileSdk = libs.versions.compileSdk.get().toInt()

    val kurobaBuildType = KurobaBuildType.fromRaw(project.findProperty("buildType")?.toString()?.toInt())
    when (kurobaBuildType) {
        KurobaBuildType.Stable -> println("Using KurobaBuildType.Stable")
        KurobaBuildType.Beta -> println("Using KurobaBuildType.Beta")
        KurobaBuildType.Dev -> println("Using KurobaBuildType.Dev")
        else -> error("Unknown buildType: ${project.findProperty("buildType")}")
    }

    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()

        applicationId = "com.github.k1rakishou.chan"
        applicationIdSuffix = ""
        buildConfigField("String", "BUILD_TYPE", "\"${kurobaBuildType.name}\"")
        // The commit hash changes with every commit which regenerates BuildConfig (and recompiles everything that uses
        // it) and invalidates the configuration cache. Only use the real hash for builds that are published.
        val commitHash = when (kurobaBuildType) {
            KurobaBuildType.Stable,
            KurobaBuildType.Beta -> gitHashProvider.get()
            KurobaBuildType.Dev -> "dev-build"
        }
        buildConfigField("String", "COMMIT_HASH", "\"${commitHash}\"")
        manifestPlaceholders["fileProviderAuthority"] = "${defaultConfig.applicationId}.fileprovider"
        manifestPlaceholders["appTheme"] = "@style/Chan.DefaultTheme"

        when (kurobaBuildType) {
          KurobaBuildType.Stable -> {
              manifestPlaceholders["appName"] = "KurobaEx"
              manifestPlaceholders["iconLoc"] = "@mipmap/ic_launcher_release"
          }
          KurobaBuildType.Beta -> {
              manifestPlaceholders["appName"] = "KurobaEx-beta"
              manifestPlaceholders["iconLoc"] = "@mipmap/ic_launcher_beta"
          }
          KurobaBuildType.Dev -> {
              manifestPlaceholders["appName"] = "KurobaEx-dev"
              manifestPlaceholders["iconLoc"] = "@mipmap/ic_launcher_dev"
          }
        }

        //            M -> Major version
        //            m -> Minor version
        //            p -> patch
        //            MmmPP
        versionCode = 10347
        versionName = "v1.3.47"

        configurations.configureEach {
            resolutionStrategy {
                force(libs.emoji2)
            }
            exclude(group = "org.jetbrains.kotlin", module = "kotlin-android-extensions-runtime")
        }

        vectorDrawables.useSupportLibrary = true
    }

    // signingConfigs must come before buildTypes
    signingConfigs {
        val releasePropsFile = file("release.properties")
        if (releasePropsFile.exists()) {
            val props = Properties().apply {
                load(FileInputStream(releasePropsFile))
            }
            create("release") {
                storeFile = file(props["keystoreFile"] as String)
                storePassword = props["keystorePass"] as String
                keyAlias = props["keyAlias"] as String
                keyPassword = props["keyPass"] as String
                enableV1Signing = true
                enableV2Signing = true
            }
        }

        val debugPropsFile = file("debug.properties")
        if (debugPropsFile.exists()) {
            val props = Properties().apply {
                load(FileInputStream(debugPropsFile))
            }
            getByName("debug") {
                storeFile = file(props["keystoreFile"] as String)
                storePassword = props["keystorePass"] as String
                keyAlias = props["keyAlias"] as String
                keyPassword = props["keyPass"] as String
                enableV1Signing = true
                enableV2Signing = true
            }
        }
    }

    splits {
        abi {
            // Building a separate apk for every ABI (+ the universal one) is only needed for releases. When only debug
            // tasks are requested (assembleDebug, installDebug, etc) build just the universal apk.
            // Android Studio's "Run" only builds the ABI of the target device either way.
            val requestedTaskNames = gradle.startParameter.taskNames
            val onlyDebugTasksRequested = requestedTaskNames.isNotEmpty() &&
                requestedTaskNames.all { taskName -> taskName.contains("debug", ignoreCase = true) }

            isEnable = !onlyDebugTasksRequested
            reset()
            include("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
            isUniversalApk = true
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard.cfg")
            isDebuggable = false
            if (signingConfigs.names.contains("release")) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        debug {
            isMinifyEnabled = false
            isDebuggable = true
            if (signingConfigs.names.contains("debug")) {
                signingConfig = signingConfigs.getByName("debug")
            }
        }
    }

    // APK rename
    applicationVariants.all {
        val variant = this

        variant.outputs
            .map { it as BaseVariantOutputImpl }
            .forEach { output ->
                val apkNameSuffix = when (kurobaBuildType) {
                  KurobaBuildType.Stable -> ""
                  KurobaBuildType.Beta -> "beta"
                  KurobaBuildType.Dev -> "dev"
                }
                val abi = output.getFilter("ABI") ?: ""

                output.outputFileName = buildString {
                    append("KurobaEx")

                    if (apkNameSuffix.isNotEmpty()) {
                        append("-")
                        append(apkNameSuffix)
                    }

                    if (abi.isNotEmpty()) {
                        append("-")
                        append(abi)
                    }

                    append(".")
                    append("apk")
                }
            }

        // Force Gradle to actually rebuild apk when we build it with a different buildType
        // (when nothing else was changed)
        variant.generateBuildConfigProvider.configure {
            inputs.property("buildType", kurobaBuildType.name)
        }
    }

    compileOptions {
        encoding = "UTF-8"
        sourceCompatibility = JavaVersion.toVersion(libs.versions.jvmTarget.get())
        targetCompatibility = JavaVersion.toVersion(libs.versions.jvmTarget.get())
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.fromTarget(libs.versions.jvmTarget.get()))
            freeCompilerArgs.addAll(FreeCompilerArgs.args)
        }
    }

    java {
        toolchain {
            languageVersion.set(JavaLanguageVersion.of(libs.versions.jvmTarget.get().toInt()))
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    lint {
        error += setOf(
            "MissingPermission",
            "ProtectedPermissions",
            "InlinedApi",
            "NewApi",
            "HardcodedDebugMode",
            "PackageManagerGetSignatures",
            "UnsafeCryptoAlgorithm",
            "TrustAllX509TrustManager"
        )
        disable += setOf(
            "StopShip",
            "AppLinksAutoVerify",
            "InvalidPackage",
            "UnusedResources",
            "SetJavaScriptEnabled"
        )

        checkAllWarnings = true
        abortOnError = true
        checkReleaseBuilds = true
        checkDependencies = false
        ignoreTestSources = true
        checkGeneratedSources = false
    }
}

detekt {
    buildUponDefaultConfig = true
    allRules = false
    config.setFrom("$projectDir/config/detekt.yml")
    baseline = file("$projectDir/config/detekt-baseline.xml")
}

dependencies {
    implementation("net.i2p.crypto:eddsa:0.3.0")
    implementation(project(":core-logger"))
    implementation(project(":core-settings"))
    implementation(project(":core-themes"))
    implementation(project(":core-spannable"))
    implementation(project(":core-common"))
    implementation(project(":core-model"))
    implementation(project(":core-parser"))

    implementation(libs.appcompat)
    implementation(libs.androidx.preferences.ktx)
    implementation(libs.constraintlayout)
    implementation(libs.slidingpanelayout)
    implementation(libs.swiperefreshlayout)
    implementation(libs.core.ktx)
    implementation(libs.work.runtime.ktx)
    implementation(libs.lifecycle.runtime.ktx)
    implementation(libs.material)
    implementation(libs.androidx.window)
    implementation(libs.compose.ui)
    implementation(libs.compose.material)
    implementation(libs.compose.ui.tooling)
    implementation(libs.compose.animation.graphics)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.activity.compose)
    implementation(libs.exoplayer.core)
    implementation(libs.exoplayer.ui)
    implementation(libs.okhttp)
    implementation(libs.okhttp.dnsoverhttps)
    implementation(libs.okhttp.logging.interceptor)
    implementation(libs.jsoup)
    implementation(libs.gif.drawable)
    // Depends on the legacy com.android.support:exifinterface. It must stay because without Jetifier the library still
    // references the legacy classes (the package is different so it doesn't conflict with the AndroidX one). The legacy
    // support-annotations are compile-time only annotations and are not needed.
    implementation(libs.subsampling.scale.image.view) {
        exclude(group = "com.android.support", module = "support-annotations")
    }
    // Used to be available only because Jetifier rewrote the legacy exifinterface of subsampling-scale-image-view
    implementation(libs.exifinterface)
    implementation(libs.autolink)
    implementation(libs.gson)
    implementation(libs.kotlin.stdlib)
    implementation(libs.kotlin.reflect)
    implementation(libs.kotlin.collections.immutable)
    implementation(libs.joda.time)
    implementation(libs.kotlin.coroutines.core)
    implementation(libs.kotlin.coroutines.android)
    implementation(libs.coroutines.rx2)
    implementation(libs.coil)
    implementation(libs.coil.compose)
    implementation(libs.voyager.core)
    implementation(libs.voyager.navigator)
    implementation(libs.voyager.transitions)
    implementation(libs.fsaf)
    implementation(libs.room.runtime)

    implementation(libs.dagger)
    ksp(libs.dagger.compiler)

    implementation(libs.moshi.kotlin)
    ksp(libs.moshi.codegen)

    implementation(libs.epoxy)
    ksp(libs.epoxy.processor)

    detektPlugins(libs.detekt.formatting)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.mockito.core)
    testImplementation(libs.mockito.kotlin)
    testImplementation(libs.powermock.module.junit4)
    testImplementation(libs.powermock.api.mockito2)
    testImplementation(libs.kotlin.coroutines.test)
}
