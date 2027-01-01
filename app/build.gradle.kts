import java.util.zip.ZipFile
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val appVersionName = (project.findProperty("appVersionName") as String?) ?: "2.7.4"
val appVersionCode = (project.findProperty("appVersionCode") as String?)?.toInt() ?: 43

android {
    namespace = "com.suibian.sunfile"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.suibian.sunfile"
        minSdk = 26
        targetSdk = 34
        versionCode = appVersionCode
        versionName = appVersionName
        vectorDrawables.useSupportLibrary = true
    }

    // 正式签名：CI 通过环境变量注入，本地缺少密钥时自动回退 debug 签名
    val keystorePath = System.getenv("SIGNING_KEYSTORE") ?: "keystore/release.jks"
    val keystoreFile = file(keystorePath)
    signingConfigs {
        if (keystoreFile.exists()) {
            create("release") {
                storeFile = keystoreFile
                storePassword = System.getenv("SIGNING_STORE_PASSWORD") ?: "sunfile2019"
                keyAlias = System.getenv("SIGNING_KEY_ALIAS") ?: "sunfile"
                keyPassword = System.getenv("SIGNING_KEY_PASSWORD") ?: "sunfile2019"
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            // 2.7.0 起正式开启 R8：此前 dex 未压缩体积 63MB，是 APK 体积与
            // 安装后内存占用的最大来源。规则见 proguard-rules.pro。
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }

    // 字体不能被压缩进 assets：Typeface 需要按 file descriptor 读原件，
    // 压缩后的条目在部分机型上会直接报「字体资源不存在」。
    androidResources {
        noCompress += listOf("ttf", "otf", "ttc")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { it.jvmArgs("--add-modules=jdk.httpserver", "--add-reads=ALL-UNNAMED=jdk.httpserver") }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }


    packaging {
        resources.excludes += setOf(
            "/META-INF/{AL2.0,LGPL2.1}",
            "META-INF/DEPENDENCIES",
            "META-INF/LICENSE*",
            "META-INF/NOTICE*",
            "META-INF/*.kotlin_module",
            // smbj 传递进来的 BouncyCastle 只用到轻量级 API（AES-CMAC / SHA-256），
            // 它自带的后量子算法表与 X.509 错误文案都用不到，这些资源约 1.3MB
            "org/bouncycastle/**"
        )
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }

}

/**
 * release 包自检：确认那些「只被反射按名字调用」的类，混淆后仍然叫原名。
 *
 * 少一个，应用就会在首帧抛异常 —— 用户看到的就是「一打开就闪退」。
 * 这类问题编译期、单元测试都发现不了，只有把 R8 产物拆开看才知道，
 * 所以每次打 release 包都跑一遍，宁可构建失败也不要发出一个点不开的包。
 */
val verifyReleaseKeeps by tasks.registering {
    group = "verification"
    description = "检查 release 包里被反射调用的类是否保留了原类名/原方法名"

    val apkFile = layout.buildDirectory.file("outputs/apk/release/app-release.apk")

    /** 必须存在的类描述符（dex 里的写法，L 开头、; 结尾） */
    val keepClasses = listOf(
        // lifecycle-runtime-compose 2.8 反射查 LocalLifecycleOwner 的入口
        "Landroidx/compose/ui/platform/AndroidCompositionLocals_androidKt;"
    )
    /** 必须存在的方法名字符串 */
    val keepMembers = listOf("getLocalLifecycleOwner")

    doLast {
        val apk = apkFile.get().asFile
        if (!apk.isFile) throw GradleException("找不到 ${apk.path}，请先执行 assembleRelease")

        val dexNames: List<Pair<String, String>> = ZipFile(apk).use { zip ->
            zip.entries().asSequence()
                .filter { it.name.matches(Regex("classes\\d*\\.dex")) }
                .sortedBy { it.name }
                .map { entry ->
                    val bytes = zip.getInputStream(entry).use { stream -> stream.readBytes() }
                    entry.name to String(bytes, Charsets.ISO_8859_1)
                }
                .toList()
        }
        if (dexNames.isEmpty()) throw GradleException("${apk.name} 里没有 classes*.dex")

        val missing = buildList {
            keepClasses.forEach { descriptor ->
                if (dexNames.none { (_, text) -> text.contains(descriptor) }) add(descriptor)
            }
            keepMembers.forEach { member ->
                if (dexNames.none { (_, text) -> text.contains(member) }) add("$member()")
            }
        }
        if (missing.isNotEmpty()) {
            throw GradleException(
                buildString {
                    appendLine("release 包缺少被反射调用的符号：${missing.joinToString()}")
                    appendLine("这些符号只被反射按名字使用，R8 会把它们改名/裁掉，应用首帧就会崩。")
                    appendLine("请检查 app/proguard-rules.pro 里对应的 -keep 规则，不要删。")
                    append("（APK：${apk.path}）")
                }
            )
        }
        logger.lifecycle("verifyReleaseKeeps：${keepClasses.size} 个类 + ${keepMembers.size} 个方法均在 release 包里保留")
    }
}

// 打完 release 包立刻自检；失败会让整个构建失败
tasks.matching { it.name == "packageRelease" }.configureEach {
    finalizedBy(verifyReleaseKeeps)
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.2")
implementation("app.cash.quickjs:quickjs-android:0.9.2")
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    // 官方 Sora Editor（LGPL-2.1）：使用官方 Maven 发布的 0.23.5 原版 AAR，本地打包避免依赖解析失败
    implementation(files("libs/sora-editor-0.24.7.aar"))
    // Sora 0.24.7 的 POM 依赖
    implementation("androidx.annotation:annotation:1.11.0")
    implementation("androidx.collection:collection:1.6.0")

    // 压缩包：7z / xz / bzip2 的读写（纯 Java，minSdk 26 起无兼容问题）
    implementation("org.apache.commons:commons-compress:1.27.1")
    implementation("org.tukaani:xz:1.10")
    // ZIP 的 AES-256 / ZipCrypto 读写（密码保护）
    implementation("net.lingala.zip4j:zip4j:2.11.5")
    // RAR4 / RAR5 只读（含 RAR5 压缩与 AES 密码/加密头）
    implementation("com.github.junrar:junrar:8.1.2")
    // material-icon-theme 的 SVG 图标渲染
    implementation("com.caverock:androidsvg-aar:1.4")
    // 图片详情里的 EXIF
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    // Neural on-device translation; language models download on demand to the device.
    implementation("com.google.mlkit:translate:17.0.3")
    // 免 Root 访问 Android/data：SAF 目录
    implementation("androidx.documentfile:documentfile:1.0.1")
    // Shizuku：把文件操作代理给 shell 进程执行，绕过普通 App 的 SELinux / scoped storage 限制
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    // 网络存储：FTP/FTPS 用 commons-net，SFTP 用 jsch，SMB2/3 用 smbj
    implementation("commons-net:commons-net:3.10.0")
    implementation("com.github.mwiede:jsch:0.2.20")
    implementation("com.hierynomus:smbj:0.13.0") {
        exclude(group = "org.slf4j", module = "slf4j-api")
    }
    implementation("org.slf4j:slf4j-api:2.0.13")
    implementation("org.slf4j:slf4j-nop:2.0.13")
    // 给改过的 APK 重签名（v1 + v2 + v3）
    implementation("com.android.tools.build:apksig:8.5.2")
    // Smali 反汇编 / 汇编：dexlib2 + baksmali + smali（纯 Java，运行期只用 antlr runtime）
    implementation("org.smali:dexlib2:2.5.2") {
        exclude(group = "com.google.code.findbugs", module = "jsr305")
    }
    implementation("org.smali:baksmali:2.5.2") {
        exclude(group = "com.google.code.findbugs", module = "jsr305")
    }
    implementation("org.smali:smali:2.5.2") {
        exclude(group = "org.antlr", module = "antlr")
        exclude(group = "com.google.code.findbugs", module = "jsr305")
        exclude(group = "com.beust", module = "jcommander")
    }
    implementation("org.antlr:antlr-runtime:3.5.2")

    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
}
