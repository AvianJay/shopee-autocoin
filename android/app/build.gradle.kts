import java.util.Properties

plugins {
    id("com.android.application")
}

// 由 Gradle 統一下載測試用的 Android API，避免測試跑到一半才去 Maven 取下一個 SDK。
// 版本對應 Robolectric 4.18.1 的 DefaultSdkProvider 與 @Config；升級時需一起更新。
val sdkIndex = layout.buildDirectory.file("robolectric/robolectric-deps.properties")
val prepareTestSdks = tasks.register("prepareTestSdks") {
    val sdks = listOf(
        "11-robolectric-6757853-i7",       // API 30
        "14-robolectric-10818077-i7",      // API 34
        "16-robolectric-13921718-2-i7",    // API 36
        "17-robolectric-16653203-i7",      // API 37
    )
    // 各自解析，否則同一 artifact 的不同版本會被 Gradle 合併。
    for (sdk in sdks) {
        val jar = dependencies.create("org.robolectric:android-all-instrumented:$sdk@jar")
        inputs.files(configurations.detachedConfiguration(jar))
    }
    outputs.file(sdkIndex)
    doLast {
        val index = Properties()
        for (jar in inputs.files) {
            val version = jar.nameWithoutExtension.removePrefix("android-all-instrumented-")
            index.setProperty("org.robolectric:android-all-instrumented:$version", jar.absolutePath)
        }
        outputs.files.singleFile.outputStream().use { index.store(it, null) }
    }
}

android {
    namespace = "tw.avianjay.autocoin"
    buildFeatures {
        buildConfig = true
    }

    compileSdk {
        version = release(36)
    }

    // CI 用 secrets 簽 release；本機沒設環境變數就只做 debug，不受影響
    val ksPath = System.getenv("KEYSTORE_PATH")
    val ksAlias = System.getenv("KEYSTORE_ALIAS")
    val ksPass = System.getenv("KEYSTORE_PASSWORD")
    val hasKeystore = !ksPath.isNullOrBlank() && !ksAlias.isNullOrBlank() && !ksPass.isNullOrBlank()

    defaultConfig {
        applicationId = "tw.avianjay.autocoin"
        minSdk { version = release(30) }
        targetSdk { version = release(36) }
        versionCode = (System.getenv("VERSION_CODE") ?: "1").toInt()
        versionName = System.getenv("VERSION_NAME") ?: "0.1.0"
        buildConfigField("String", "BUILD_TIME", "\"${System.getenv("BUILD_TIME") ?: "本機建置"}\"")
        buildConfigField("String", "BUILD_COMMIT", "\"${System.getenv("BUILD_COMMIT") ?: "本機"}\"")
    }

    signingConfigs {
        if (hasKeystore) {
            create("release") {
                storeFile = file(ksPath!!)
                storePassword = ksPass
                keyAlias = ksAlias
                keyPassword = ksPass
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (hasKeystore) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.dependsOn(prepareTestSdks)
            it.systemProperty("robolectric-deps.properties", sdkIndex.get().asFile.absolutePath)
            // Robolectric 在 JDK 21 需要存取這些 JDK 內部 API。
            it.jvmArgs(
                "--add-opens=java.base/java.lang=ALL-UNNAMED",
                "--add-opens=java.base/java.util=ALL-UNNAMED",
                "--add-opens=java.base/java.io=ALL-UNNAMED",
                "--add-opens=java.base/java.net=ALL-UNNAMED",
                "--add-opens=java.base/java.security=ALL-UNNAMED",
                "--add-opens=java.base/java.text=ALL-UNNAMED",
                "--add-opens=java.base/jdk.internal.access=ALL-UNNAMED",
                "--add-opens=java.desktop/java.awt.font=ALL-UNNAMED",
                "--add-opens=jdk.compiler/com.sun.tools.javac.api=ALL-UNNAMED",
            )
        }
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
}
