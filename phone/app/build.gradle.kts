plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    // 插件 manifest/注册表用 kotlinx.serialization(依赖已经在 libs 里,core 也在用)
    alias(libs.plugins.kotlin.serialization)
}

// 关于页上的构建编号:当前提交的短哈希;没有 git(如从源码包编译)时写 dev
val gitHash: String = runCatching {
    providers.exec { commandLine("git", "rev-parse", "--short=7", "HEAD") }.standardOutput.asText.get().trim()
}.getOrNull()?.takeIf { it.isNotEmpty() } ?: "dev"

android {
    namespace = "com.wangzan101.mika"
    compileSdk = 36

    defaultConfig {
        // 我们自己的编号:和原版 Mika、和旧手机端(com.ufo.galaxy)都能并排装;代码的包名(namespace)照原样
        applicationId = "com.ufo.galaxy.phone"
        minSdk = 29
        targetSdk = 35
        versionCode = 73
        versionName = "0.1.72"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "GIT_HASH", "\"$gitHash\"")
        // 关于页版本号后的 Beta 标记;出正式版时改成 false
        buildConfigField("boolean", "BETA", "true")
        buildConfigField("boolean", "ADB_LOGS", "false")
    }

    // 沙箱程序只有 arm64 版本(jniLibs/arm64-v8a);APK 不限 ABI,别的设备照常安装、显示「此设备不支持沙箱」。
    // 沙箱程序要从 nativeLibraryDir 直接执行,安装时必须解到磁盘
    packaging {
        jniLibs {
            useLegacyPackaging = true
            // 离线识别(sherpa-onnx AAR)只用 arm64-v8a;AAR 里另外几种架构的库不打进 APK,别的设备显示「此设备不支持离线识别」。
            // 按文件名前缀排除(以后版本多出的 sherpa/onnxruntime 库也排除);不整目录排除,ML Kit 等别的库这些架构照常带
            excludes += listOf("armeabi-v7a", "x86", "x86_64").flatMap { abi -> listOf("lib/$abi/libsherpa-onnx*.so", "lib/$abi/libonnxruntime*.so") }
            // Tesseract4Android (Arabic-script screen reading) likewise ships arm64-v8a only
            excludes += listOf("armeabi-v7a", "x86", "x86_64").flatMap { abi ->
                listOf("libtesseract.so", "libleptonica.so", "libpngx.so", "libjpeg.so").map { "lib/$abi/$it" }
            }
            // ChatGPT Skydive 的 WebRTC 库(每种架构约 12 MB)同样只带 arm64-v8a;别的架构上加载不了就不提供 Skydive
            excludes += listOf("armeabi-v7a", "x86", "x86_64").map { abi -> "lib/$abi/libjingle_peerconnection_so.so" }
        }
    }

    // 发布用的包(perf、release)按架构再出一份:除了全架构包,另出只带 arm64-v8a 原生库的小包。
    // 两个包代码、资源、版本号、签名都一样,只差 lib/ 下的其他架构;各自是完整 APK,不是一起安装的拆分包。
    // 产物:app-universal-<类型>.apk、app-arm64-v8a-<类型>.apk。拆分对所有构建类型生效,
    // 所以只在这次构建要出 perf/release 包时打开,单独构建调试包时产物仍是 app-debug.apk。
    splits {
        abi {
            isEnable = gradle.startParameter.taskNames.any { Regex("(?i)(perf|release)").containsMatchIn(it) }
            reset()
            include("arm64-v8a")
            isUniversalApk = true
        }
    }
    // 自带的运行环境(assets/runtime/rootfs.tar.xz,tools/sandbox/build-runtime.py 生成)已是 xz,不再压一遍
    // 组件库的开发页 assets/miniapp-lib/1/test.html 留在源码里(在那个目录起本地服务器就能打开),不进 APK;
    // 写了这一项就不再套 aapt 的缺省规则,前面几条照抄缺省(隐藏文件、版本库目录、备份文件)
    androidResources {
        noCompress += "xz"
        // Tesseract assets.openFd() requires an uncompressed entry; traineddata is already compressed
        noCompress += "traineddata"
        ignoreAssetsPatterns += listOf(
            "!.svn", "!.git", "!.ds_store", "!*.scc", ".*", "<dir>_*", "!CVS", "!thumbs.db", "!picasa.ini", "!*~",
            "!test.html",
        )
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // 评测任务集(仓库根目录 eval/tasks)打进测试包的 assets,真机评测跑器从那里读题
    sourceSets.getByName("androidTest").assets.srcDir(rootProject.file("eval/tasks"))
    // 「用 Tailscale」远程连接的子进程(companions/tailscale,Go 写的):构建时现编成 arm64 的 libmikats.so 放进 APK,
    // 和沙箱程序一样从 nativeLibraryDir 直接执行。别的架构不带,远程页只给自建网关。
    sourceSets.getByName("main").jniLibs.srcDir(layout.buildDirectory.dir("generated/tailscale/jniLibs"))

    buildTypes {
        // 真机验收时并排安装,保留发行版和用户数据;默认构建标识不变。
        if (providers.gradleProperty("devInstall").isPresent) getByName("debug") {
            applicationIdSuffix = ".dev"
            resValue("string", "app_name", "Galaxy Dev")
        }
        // 看流畅度用的包:和发布版一样不可调试(调试包不做预先编译,界面慢好几倍,手感不作数),
        // 用本机调试签名,能直接覆盖调试包、保留数据;可被性能工具采样。./gradlew :app:assemblePerf
        create("perf") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            isProfileable = true
            matchingFallbacks += "release"
            // 真机比较滑动手感也用优化包,仍覆盖 .dev 测试版并保留它的数据。
            if (providers.gradleProperty("devInstall").isPresent) {
                applicationIdSuffix = ".dev"
                resValue("string", "app_name", "Galaxy Dev")
            }
        }
        // 本地日志检查包：并排安装，允许 adb run-as，首次启动即记录详细 Trace。
        create("logs") {
            initWith(getByName("perf"))
            applicationIdSuffix = ".logs"
            versionNameSuffix = "-logs"
            isDebuggable = true
            isProfileable = false
            resValue("string", "app_name", "Galaxy Logs")
            buildConfigField("boolean", "ADB_LOGS", "true")
            matchingFallbacks += "release"
        }
    }

    buildFeatures {
        compose = true
        aidl = true
        buildConfig = true
    }

    // 存量问题冻结在 lint-baseline.xml,CI 只拦新增;重新生成:./gradlew :app:updateLintBaseline
    lint {
        baseline = file("lint-baseline.xml")
        lintConfig = file("lint.xml")
    }
}

kotlin {
    jvmToolchain(17)
}

val tailscaleBinary = tasks.register<Exec>("tailscaleBinary") {
    description = "Cross-compiles companions/tailscale into jniLibs/arm64-v8a/libmikats.so (needs Go)"
    val output = layout.buildDirectory.file("generated/tailscale/jniLibs/arm64-v8a/libmikats.so")
    workingDir(rootProject.file("companions/tailscale"))
    inputs.files(fileTree(rootProject.file("companions/tailscale")) { include("*.go", "go.mod", "go.sum"); exclude("*_test.go") })
    outputs.file(output)
    environment("GOOS", "android"); environment("GOARCH", "arm64"); environment("CGO_ENABLED", "0")
    environment("GOCACHE", rootProject.layout.buildDirectory.dir("go-cache").get().asFile.absolutePath)
    doFirst { output.get().asFile.parentFile.mkdirs() }
    commandLine("go", "build", "-trimpath", "-buildvcs=false", "-ldflags=-s -w", "-o", output.get().asFile.absolutePath, ".")
}
tasks.matching { it.name.startsWith("merge") && it.name.endsWith("JniLibFolders") }.configureEach { dependsOn(tailscaleBinary) }

// 手机自己的模型的推理进程(llama.cpp 的 llama-server),也在打包时现编
apply(from = "llama-server.gradle")

dependencies {
    implementation(project(":core"))
    implementation(project(":shared-protocol"))
    implementation(project(":shared-transport"))
    implementation(libs.protobuf.lite)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.window)
    implementation(libs.androidx.webkit)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.xz)
    implementation(libs.commonmark)
    implementation(libs.haze)
    implementation(libs.commonmark.ext.gfm.tables)
    implementation(libs.commonmark.ext.gfm.strikethrough)
    // 两种识别模型都随 APK 安装；首次使用不依赖 Play 服务下载。
    implementation(libs.mlkit.text.recognition)
    implementation(libs.mlkit.text.recognition.chinese)
    // 微信绑定二维码只在本机编码，不调用在线图片服务。
    implementation(libs.zxing.core)
    // ChatGPT Skydive:手机屏画面经 WebRTC 推给 Skydive
    implementation(libs.webrtc)
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    // 离线语音识别:sherpa-onnx 2.0.3(静态链接 onnxruntime),不在 Maven 上,放在 app/libs,校验值见 app/libs/README.md
    implementation(files("libs/sherpa-onnx-2.0.3-static.aar"))
    // 认屏上的阿拉伯字母维吾尔文(ML Kit 自带模型不认):Tesseract4Android 4.9.0,只在 JitPack 上,放在 app/libs
    implementation(files("libs/tesseract4android-4.9.0.aar"))

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    // 跨设备的共享传输层用安卓自带的 org.json,JVM 测试里给一份真的
    testImplementation(libs.json)
    // 沙箱路径契约(core 的 testFixtures):AndroidSandbox 在 JVM 与真机上都跑同一套
    testImplementation(testFixtures(project(":core")))
    androidTestImplementation(testFixtures(project(":core")))

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    // Compose BOM 的旧传递版本在 Android 17 上调用已移除的 InputManager.getInstance。
    androidTestImplementation(libs.androidx.test.espresso)
    androidTestImplementation(libs.okhttp.mockwebserver)
    androidTestImplementation(libs.junit)
}

// JVM 单测只在 debug 上跑:release/perf/logs 的代码与 debug 相同,各编一遍、跑一遍只是重复(裸 :app:test 还会因此内存不够)
androidComponents {
    beforeVariants { variant -> if (variant.buildType != "debug") variant.enableUnitTest = false }
}

// 发布包签名:assembleRelease 出包后接着用发布密钥签,并带上从旧证书(早期版本用的本机调试证书)换到发布密钥的
// 证明 signing/mika.lineage,装着旧版的手机能直接覆盖升级。密钥和密码只放在本机 ~/.gradle/gradle.properties
// (mikaReleaseStoreFile / mikaReleaseStorePassword / mikaReleaseKeyAlias / mikaOldStoreFile),缺了就跳过,
// 产物仍只是 *-unsigned.apk。签好的包:outputs/apk/release/Mika-v<版本>.apk、Mika-v<版本>-arm64.apk。说明见 docs/dev/release.md
val releaseSigning: Map<String, String?> =
    listOf("mikaReleaseStoreFile", "mikaReleaseStorePassword", "mikaReleaseKeyAlias", "mikaOldStoreFile")
        .associateWith { providers.gradleProperty(it).orNull }
val signReleaseApks by tasks.registering {
    description = "Signs the release APKs with the release key and the rotation lineage from the old certificate."
    onlyIf { releaseSigning.values.all { it != null } }
    val version = android.defaultConfig.versionName
    val dir = layout.buildDirectory.dir("outputs/apk/release")
    val lineage = file("signing/mika.lineage")
    val apksigner = android.sdkDirectory.resolve("build-tools/${android.buildToolsVersion}/apksigner")
    doLast {
        val out = dir.get().asFile
        mapOf("universal" to "Galaxy-v$version.apk", "arm64-v8a" to "Galaxy-v$version-arm64.apk").forEach { (abi, name) ->
            val signed = out.resolve(name)
            val process = ProcessBuilder(
                apksigner.path, "sign",
                // 第一个签名者是旧证书:v1/v2 签名和换钥证明都要它
                "--ks", releaseSigning.getValue("mikaOldStoreFile"), "--ks-pass", "pass:android",
                "--ks-key-alias", "androiddebugkey", "--key-pass", "pass:android",
                "--next-signer", "--ks", releaseSigning.getValue("mikaReleaseStoreFile"),
                "--ks-pass", "env:MIKA_RELEASE_STORE_PASSWORD", "--ks-key-alias", releaseSigning.getValue("mikaReleaseKeyAlias"),
                "--lineage", lineage.path,
                // 默认只在 Android 13+ 换用新密钥;minSdk 29 的手机都认 v3 换钥,统一从 Android 9 起用新密钥
                "--rotation-min-sdk-version", "28",
                "--out", signed.path, out.resolve("app-$abi-release-unsigned.apk").path,
            ).inheritIO()
            process.environment()["MIKA_RELEASE_STORE_PASSWORD"] = releaseSigning.getValue("mikaReleaseStorePassword")
            check(process.start().waitFor() == 0) { "apksigner failed for $name" }
            out.resolve("$name.idsig").delete()
        }
    }
}
tasks.matching { it.name == "assembleRelease" }.configureEach { finalizedBy(signReleaseApks) }

// LicensesTest 读仓库的 licenses/THIRD_PARTY_NOTICES.md:让它参与测试的增量判断
tasks.withType<Test>().configureEach {
    inputs.file(rootProject.file("licenses/THIRD_PARTY_NOTICES.md")).withPropertyName("thirdPartyNotices")
}
