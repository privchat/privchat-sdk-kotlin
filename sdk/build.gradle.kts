import org.gradle.internal.os.OperatingSystem
import javax.inject.Inject
import java.util.Properties
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    kotlin("plugin.serialization") version "2.5.0"
    alias(libs.plugins.androidLibrary)
    `maven-publish`
}

group = "com.netonstream.privchat"
version = "1.0.0-beta.1"

// ========== 100% Native Stack（不含 JVM）==========
// 架构：Rust Core + FFI + Kotlin/Native + KuiklyUI
// - androidTarget()：Android（JNI → .so）
// - ios/macos/linux/mingw：Kotlin/Native → .a / .so / .dll（纯原生二进制，不依赖 JVM）
// - 不配置 jvm()：避免编译负担，与 KuiklyUI Native-first 一致

kotlin {
    jvmToolchain(17)

    androidTarget()

    // Apple 平台（iosMain 一等公民 + macOS）
    // 配置 cinterop 链接 Rust FFI 静态库
    val privchatFfiDefFile = file("src/nativeInterop/cinterop/privchat_sdk_ffi.def")

    listOf(
        iosX64(),
        iosArm64(),
        iosSimulatorArm64(),
        macosArm64(),
    ).forEach { target ->
        target.binaries.framework {
            baseName = "sdk"
            isStatic = true
        }

        // 配置 cinterop 链接 privchat-ffi
        target.compilations.getByName("main") {
            cinterops {
                // One cinterop serving both the generated bindings and the
                // vendored uniffi runtime: since uniffi-kotlin-multiplatform-
                // bindings 1.x both refer to C declarations as `cinterop.X`.
                create("privchat_sdk_ffi") {
                    defFile(privchatFfiDefFile)
                    packageName("cinterop")
                    includeDirs {
                        allHeaders(project.file("src/nativeInterop/cinterop/headers"))
                    }
                }
            }
        }
    }

    // Desktop Native 暂不启用（缺少 cinterop FFI 绑定）
    // linuxX64()
    // mingwX64()

    targets.all {
        compilations.all {
            compilerOptions.configure {
                freeCompilerArgs.add("-Xexpect-actual-classes")
            }
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(libs.kotlinx.coroutines.core)
            implementation("org.jetbrains.kotlinx:atomicfu:0.28.0")
            // Later Okio Native artifacts require Kotlin 2.2 ABI despite their POM.
            implementation("com.squareup.okio:okio:3.15.0")
            implementation("org.jetbrains.kotlinx:kotlinx-datetime:0.8.0")
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
        }
        androidMain.dependencies {
            implementation("androidx.annotation:annotation:1.9.1")
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
            implementation("net.java.dev.jna:jna:5.19.1@aar")
        }
    }
}

android {
    namespace = "com.netonstream.privchat.sdk"
    ndkVersion = libs.versions.ndk.get()
    compileSdk = 36
    defaultConfig { minSdk = 24 }
    buildFeatures { buildConfig = false }
    sourceSets["main"].jniLibs.srcDirs(layout.buildDirectory.dir("generated/jniLibs"))
}

val checkSdkLayering = tasks.register<Exec>("checkSdkLayering") {
    group = "verification"
    description = "Reject App-to-UniFFI bypasses, platform JSON contracts, and attachment lifecycle drift"
    workingDir = rootProject.projectDir
    commandLine("bash", rootProject.file("scripts/check-sdk-layering.sh").absolutePath)
}

tasks.matching { it.name == "check" }.configureEach { dependsOn(checkSdkLayering) }

// ========== Privchat FFI 配置 ==========
val os = OperatingSystem.current()!!
val privchatRustDir = rootProject.layout.projectDirectory.dir("../privchat-sdk/crates/privchat-sdk-ffi")
val privchatSdkDir = rootProject.layout.projectDirectory.dir("../privchat-sdk")
val privchatWorkspaceTargetDir = rootProject.layout.projectDirectory.dir("../privchat-sdk/target/release")
val privchatHostLibName = when {
    os.isMacOsX -> "libprivchat_sdk_ffi.dylib"
    os.isWindows -> "privchat_sdk_ffi.dll"
    else -> "libprivchat_sdk_ffi.so"
}
val privchatHostLibFile = privchatWorkspaceTargetDir.file(privchatHostLibName)
// 必须覆盖 APK 里会出现的**全部** ABI:JNA 等第三方库自带 armeabi-v7a/x86 的 .so,
// 只要有一个 ABI 缺我们的 FFI,设备一旦以该 ABI 启动进程就会
// `dlopen failed: libprivchat_sdk_ffi.so not found` 直接卡在登录页(2026-07-27 生产)。
// androidApp 侧用 abiFilters 锁到同一份清单,保证「有 ABI 就有 FFI」。
//
// 2026-09-08 起只发 arm64-v8a。32 位 ARM 设备最后一批出货在 2019 年前后,minSdk 24
// 也早就把它们中的大多数挡在外面;为它们多打一份 FFI(约 12MB)让每个 64 位用户都多下
// 一半的包。清单缩短不违反上面那条不变量——不变量要的是「APK 里有的 ABI 都得有 FFI」,
// 不是「所有 ABI 都要在」。
val targetAbis = listOf("arm64-v8a")
val localProps = Properties()
rootProject.file("local.properties").takeIf { it.exists() }?.reader()?.use { localProps.load(it) }
val ndkDirPath = localProps.getProperty("ndk.dir") ?: run {
    val sdkDir = localProps.getProperty("sdk.dir") ?: ""
    if (sdkDir.isNotEmpty()) "$sdkDir/ndk/${libs.versions.ndk.get()}" else null
}

val cargoPath = localProps.getProperty("cargo.dir")?.let { "$it/cargo${if (os.isWindows) ".exe" else ""}" }
    ?: System.getenv("CARGO_HOME")?.let { "$it/bin/cargo${if (os.isWindows) ".exe" else ""}" }
    ?: "${System.getProperty("user.home")}/.cargo/bin/cargo${if (os.isWindows) ".exe" else ""}"
// A rustup proxy can switch toolchains when Cargo enters a dependency's
// directory (e.g. dashmap pins 1.85). Prefer the compiler next to an explicitly
// configured Cargo distribution, while respecting caller overrides and proxies.
val ffiRustc = providers.environmentVariable("RUSTC").orElse(providers.provider {
    localProps.getProperty("cargo.dir")?.let { dir ->
        File(dir, if (os.isWindows) "rustc.exe" else "rustc")
            .takeIf { it.canExecute() && it.parentFile.parentFile?.resolve("lib/rustlib")?.isDirectory == true }
            ?.absolutePath
    }
})
val privchatFfiManifest = privchatRustDir.file("Cargo.toml")

fun runGitInSdk(vararg args: String): String = try {
    val p = ProcessBuilder(listOf("git") + args)
        .directory(privchatSdkDir.asFile)
        .redirectErrorStream(true)
        .start()
    val out = p.inputStream.bufferedReader().readText().trim()
    p.waitFor()
    if (p.exitValue() == 0) out else ""
} catch (_: Exception) { "" }

val sdkGitShaProvider = providers.provider {
    val sha = runGitInSdk("rev-parse", "--short=8", "HEAD")
    val dirty = runGitInSdk("status", "--porcelain").lines().any { it.isNotBlank() }
    val base = sha.ifEmpty { "unknown" }
    if (dirty && base != "unknown") "$base-dirty" else base
}

val cargoBuildAndroid = tasks.register<CargoNdkTask>("privchatCargoBuildAndroid") {
    abis.set(targetAbis)
    cargoBin.set(providers.provider { cargoPath })
    rustcBin.set(ffiRustc)
    rustDir.set(privchatRustDir)
    jniOut.set(layout.buildDirectory.dir("generated/jniLibs"))
    ndkDir.set(ndkDirPath ?: "")
    gitSha.set(sdkGitShaProvider)
    inputs.property("nativeDebugSymbols", "line-tables-v1")
}

val cargoBuildHost = tasks.register<CargoHostTask>("privchatCargoBuildHost") {
    cargoBin.set(providers.provider { cargoPath })
    rustcBin.set(ffiRustc)
    rustDir.set(privchatRustDir)
    sdkSourceDir.set(privchatSdkDir)
    jniOut.set(layout.buildDirectory.dir("nativeLibs/privchat"))
    gitSha.set(sdkGitShaProvider)
}

tasks.named("preBuild") { dependsOn(cargoBuildAndroid) }
tasks.matching { it.name.contains("JniLibFolders") || (it.name.contains("merge") && it.name.contains("NativeLibs")) }
    .configureEach { dependsOn(cargoBuildAndroid) }

// Keep iOS Rust static libraries fresh so Xcode/Gradle never links stale symbols.
fun registerAppleFfiBuildTask(taskName: String, targetTriple: String) = tasks.register<Exec>(taskName) {
    val outputLib = rootProject.file("../privchat-sdk/target/$targetTriple/release/libprivchat_sdk_ffi.a")
    group = "build"
    description = "Build privchat-sdk-ffi for $targetTriple"
    workingDir = rootProject.file("../privchat-sdk")
    ffiRustc.orNull?.let { environment("RUSTC", it) }
    inputs.file(privchatFfiManifest)
    inputs.property("gitSha", sdkGitShaProvider)
    outputs.file(outputLib)
    // Cargo tracks uncommitted sources, Cargo.lock and transitive local path dependencies.
    outputs.upToDateWhen { false }
    doFirst {
        environment("GIT_SHA", sdkGitShaProvider.get())
        environment("FFI_BUILD_TIMESTAMP", OffsetDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss XXX")))
    }
    commandLine(
        cargoPath,
        "build",
        "--manifest-path", privchatFfiManifest.asFile.absolutePath,
        "--package", "privchat-sdk-ffi",
        "--release",
        "--target", targetTriple
    )
}

val cargoBuildIosArm64 = registerAppleFfiBuildTask("privchatCargoBuildIosArm64", "aarch64-apple-ios")
val cargoBuildIosSimulatorArm64 = registerAppleFfiBuildTask("privchatCargoBuildIosSimulatorArm64", "aarch64-apple-ios-sim")
val cargoBuildIosX64 = registerAppleFfiBuildTask("privchatCargoBuildIosX64", "x86_64-apple-ios")
val cargoBuildMacosArm64 = registerAppleFfiBuildTask("privchatCargoBuildMacosArm64", "aarch64-apple-darwin")

val appleFfiTasks = mapOf(
    "IosArm64" to cargoBuildIosArm64,
    "IosSimulatorArm64" to cargoBuildIosSimulatorArm64,
    "IosX64" to cargoBuildIosX64,
    "MacosArm64" to cargoBuildMacosArm64,
)
tasks.matching { it.name.startsWith("cinterop") }.configureEach {
    appleFfiTasks.entries.firstOrNull { name.endsWith(it.key) }?.let {
        dependsOn(it.value)
        // staticLibraries embeds the archive in the klib; ordering alone cannot invalidate it.
        inputs.files(it.value.map { task -> task.outputs.files })
            .withPropertyName("privchatFfiStaticLibrary")
            .withPathSensitivity(PathSensitivity.NONE)
    }
}

tasks.register("privchatCargoBuildAppleFfi") {
    group = "build"
    description = "Build privchat-sdk-ffi static libraries for all Apple targets (manual trigger)"
    dependsOn(cargoBuildIosArm64, cargoBuildIosSimulatorArm64, cargoBuildIosX64, cargoBuildMacosArm64)
}

// ========== Custom tasks ==========
@DisableCachingByDefault(because = "Builds native code")
abstract class CargoHostTask @Inject constructor(private val execOps: org.gradle.process.ExecOperations) : DefaultTask() {
    @get:Input abstract val cargoBin: Property<String>
    @get:Optional @get:Input abstract val rustcBin: Property<String>
    @get:InputDirectory abstract val rustDir: DirectoryProperty
    @get:Optional @get:InputDirectory abstract val sdkSourceDir: DirectoryProperty
    @get:OutputDirectory abstract val jniOut: DirectoryProperty
    @get:Input abstract val gitSha: Property<String>

    @TaskAction
    fun run() {
        val rustDirFile = rustDir.get().asFile
        val buildTime = OffsetDateTime.now()
            .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss XXX"))
        execOps.exec {
            workingDir = rustDirFile
            rustcBin.orNull?.let { environment("RUSTC", it) }
            environment("GIT_SHA", gitSha.get())
            environment("FFI_BUILD_TIMESTAMP", buildTime)
            commandLine(cargoBin.get(), "build", "--release")
        }
        val libName = when {
            OperatingSystem.current().isMacOsX -> "libprivchat_sdk_ffi.dylib"
            OperatingSystem.current().isWindows -> "privchat_sdk_ffi.dll"
            else -> "libprivchat_sdk_ffi.so"
        }
        val libSource = rustDirFile.parentFile.parentFile.resolve("target/release/$libName")
        if (!libSource.exists()) throw GradleException("Library not found: $libSource")
        jniOut.get().asFile.mkdirs()
        libSource.copyTo(jniOut.get().asFile.resolve(libName), overwrite = true)
    }
}

@DisableCachingByDefault(because = "Builds native code")
abstract class CargoNdkTask @Inject constructor(private val execOps: org.gradle.process.ExecOperations) : DefaultTask() {
    @get:Input abstract val abis: ListProperty<String>
    @get:Input abstract val cargoBin: Property<String>
    @get:Optional @get:Input abstract val rustcBin: Property<String>
    @get:InputDirectory abstract val rustDir: DirectoryProperty
    @get:OutputDirectory abstract val jniOut: DirectoryProperty
    @get:Optional @get:Input abstract val ndkDir: Property<String>
    @get:Input abstract val gitSha: Property<String>

    @TaskAction
    fun run() {
        val rustDirFile = rustDir.get().asFile
        val outDir = jniOut.get().asFile
        outDir.mkdirs()
        val ndk = ndkDir.get().takeIf { it.isNotEmpty() }
            ?: throw GradleException("NDK path not found. Add ndk.dir to local.properties or ensure sdk.dir points to Android SDK with NDK installed.")
        val buildTime = OffsetDateTime.now()
            .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss XXX"))
        abis.get().forEach { abi ->
            execOps.exec {
                workingDir = rustDirFile
            rustcBin.orNull?.let { environment("RUSTC", it) }
                environment("ANDROID_NDK_HOME", ndk)
                // AGP extracts symbols before stripping the installed library.
                environment("CARGO_PROFILE_RELEASE_DEBUG", "1")
                environment("CARGO_PROFILE_RELEASE_STRIP", "none")
                environment("GIT_SHA", gitSha.get())
                environment("FFI_BUILD_TIMESTAMP", buildTime)
                commandLine(cargoBin.get(), "ndk", "-t", abi, "-o", outDir.absolutePath, "build", "--release")
            }
        }
    }
}

// ========== Maven 发布（供其他项目依赖）==========
// 发布到本地：./gradlew :sdk:publishToMavenLocal
// 其他项目：repositories { mavenLocal(); ... } 然后 implementation("com.netonstream.privchat:sdk:0.1.0")
// artifactId 由 Gradle/KMP 按各平台自动生成，不要统一覆盖为同一 id
publishing {
    publications.withType<MavenPublication>().configureEach {
        groupId = "com.netonstream.privchat"
        version = project.version.toString()
    }
}
