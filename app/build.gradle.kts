// CarlinkKit —— 荣耀车联（com.hihonor.auto）增强（纯 root 实现，无 LSPosed 依赖）
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "top.carlinkkit"
    // CI 里若装不到 android-37，可用 -PcompileSdk=N 回退到已装平台
    compileSdk = (providers.gradleProperty("compileSdk").orNull)?.toIntOrNull() ?: 37

    defaultConfig {
        applicationId = "io.github.shy786484.honorcartool"
        minSdk = 26
        targetSdk = 34

        val versionProps = Properties()
        val versionPropsFile = file("version.properties")
        if (versionPropsFile.isFile) versionPropsFile.inputStream().use { versionProps.load(it) }
        versionCode = versionProps.getProperty("versionCode")?.toIntOrNull() ?: 100
        versionName = versionProps.getProperty("versionName") ?: "1.0.0"

        ndk { abiFilters += listOf("arm64-v8a") }
    }

    val signingProps: Map<String, String> =
        file("../signing.properties").takeIf { it.isFile }?.readLines()
            ?.filter { '=' in it }?.associate {
                val (k, v) = it.split('=', limit = 2)
                k.trim() to v.trim()
            } ?: emptyMap()
    fun prop(name: String): String? = providers.gradleProperty(name).orElse(signingProps[name] ?: "").get().ifBlank { null }
    val stableCreds = listOf("KeystoreFile", "StorePassword", "KeyAlias", "KeyPassword").mapNotNull { name ->
        prop(name)?.let { name to it }
    }
    if (stableCreds.size == 4) {
        signingConfigs.create("stable") {
            val creds = stableCreds.toMap()
            storeFile = file(creds.getValue("KeystoreFile"))
            storePassword = creds.getValue("StorePassword")
            keyAlias = creds.getValue("KeyAlias")
            keyPassword = creds.getValue("KeyPassword")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("stable") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.fromTarget("17"))
        }
    }

    packaging {
        // 不能 excludes += "**"：那会连 META-INF/xposed/* 一起过滤掉，
        // LSPosed 就认不出这是模块（实测打出 1.09MB 但 meta 为空）。
        resources {
            excludes += listOf(
                "META-INF/*.version",
                "META-INF/*.kotlin_module",
                "META-INF/*.sf",
                "META-INF/*.rsa",
                "META-INF/*.dsa",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/com/**",
                "kotlin/**",
                "DebugProbesKt.bin",
            )
        }
    }

    // LSPosed 读取 META-INF/xposed/{module.prop,java_init.list,scope.list} 识别模块
    androidResources {
        noCompress += listOf("module.prop", "java_init.list", "scope.list")
    }
}

dependencies {
    // Material 3 + Compose（不再需要 libxposed / dexkit）
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.animation)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.core)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.activity.compose)
    implementation(libs.androidx.core.ktx)

    // libxposed：模块接口（compileOnly，运行时由 LSPosed 提供）+ 服务（用于读取模块启用状态）
    compileOnly(libs.libxposed.api)
    implementation(libs.libxposed.service)

    testImplementation(libs.junit)
}
