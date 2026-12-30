import java.net.URI
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

plugins {
    id("com.android.application")
}

// ---------------------------------------------------------------------------------------------
// Native library: tinyasr (Rust), cross-compiled for arm64 Android with the NDK's clang.
// ---------------------------------------------------------------------------------------------

val rustTarget = "aarch64-linux-android"
val tinyasrSrc: File = rootProject.file("third_party/tinyasr")
val tinyasrTargetDir: Provider<Directory> = layout.buildDirectory.dir("tinyasr")
val tinyasrLib: Provider<RegularFile> = tinyasrTargetDir.map { it.file("$rustTarget/release/libtinyasr.a") }

val buildTinyasr by tasks.registering(Exec::class) {
    description = "Builds libtinyasr.a for $rustTarget with cargo."
    inputs.dir(tinyasrSrc.resolve("src"))
    inputs.file(tinyasrSrc.resolve("Cargo.toml"))
    outputs.file(tinyasrLib)
    workingDir = tinyasrSrc
    val ndkDir = androidComponents.sdkComponents.ndkDirectory
    doFirst {
        val host = if (System.getProperty("os.name").startsWith("Mac")) "darwin-x86_64" else "linux-x86_64"
        val bin = ndkDir.get().asFile.resolve("toolchains/llvm/prebuilt/$host/bin")
        environment("CC_aarch64_linux_android", bin.resolve("aarch64-linux-android26-clang").path)
        environment("AR_aarch64_linux_android", bin.resolve("llvm-ar").path)
    }
    commandLine(
        "cargo", "build", "--release", "--features", "c-api",
        "--target", rustTarget, "--target-dir", tinyasrTargetDir.get().asFile.path,
    )
}

// ---------------------------------------------------------------------------------------------
// Models: downloaded from Hugging Face at a pinned revision, verified, and unpacked into assets.
// ---------------------------------------------------------------------------------------------

abstract class FetchModels : DefaultTask() {
    @get:Input abstract val revision: Property<String>
    @get:Input abstract val files: MapProperty<String, String>   // file name -> sha256 of the .gz
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun fetch() {
        val out = outputDir.get().asFile
        for ((name, sha) in files.get()) {
            val target = out.resolve(name.removeSuffix(".gz"))
            if (target.exists()) continue
            val url = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/${revision.get()}/models/$name"
            logger.lifecycle("Downloading $url")
            val bytes = URI(url).toURL().openStream().use { it.readBytes() }
            val got = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            check(got == sha) { "Checksum mismatch for $name: expected $sha, got $got" }
            val tmp = out.resolve("${target.name}.tmp")
            GZIPInputStream(bytes.inputStream()).use { input -> tmp.outputStream().use { input.copyTo(it) } }
            tmp.renameTo(target)
        }
    }
}

val fetchModels by tasks.registering(FetchModels::class) {
    description = "Downloads the en-es-it-pt TinyASR model and the Silero VAD."
    revision = "0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239"
    files = mapOf(
        "en-es-it-pt.tzf.gz" to "7f2dcfcf16abd076769291aff538afa48ae08697c1ec69b90c7b9896f28b2e20",
        "silero_vad.onnx.gz" to "4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13",
    )
    outputDir = layout.buildDirectory.dir("generated/models")
}

// ---------------------------------------------------------------------------------------------
// Android
// ---------------------------------------------------------------------------------------------

android {
    namespace = "app.dictado"
    compileSdk = 36
    ndkVersion = "29.0.14206865"

    defaultConfig {
        applicationId = "app.dictado"
        minSdk = 29
        targetSdk = 36
        versionCode = 2
        versionName = "0.2.0"
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DANDROID_STL=none",
                    "-DTINYASR_INCLUDE=${tinyasrSrc.resolve("include").path}",
                    "-DTINYASR_LIB=${tinyasrLib.get().asFile.path}",
                )
            }
        }
    }

    // Release key: from Gradle properties outside the repo (e.g. ~/.gradle/gradle.properties):
    //   dictado.storeFile, dictado.storePassword, dictado.keyAlias, dictado.keyPassword
    // Without them, release builds are signed with the debug key so they still install.
    val releaseKey = providers.gradleProperty("dictado.storeFile").orNull
    signingConfigs {
        if (releaseKey != null) {
            create("release") {
                storeFile = file(releaseKey)
                storePassword = providers.gradleProperty("dictado.storePassword").get()
                keyAlias = providers.gradleProperty("dictado.keyAlias").get()
                keyPassword = providers.gradleProperty("dictado.keyPassword").get()
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    externalNativeBuild {
        cmake { path = file("src/main/cpp/CMakeLists.txt") }
    }

    androidResources { noCompress += listOf("tzf", "onnx") }
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(fetchModels, FetchModels::outputDir)
    }
}

tasks.named("preBuild") { dependsOn(buildTinyasr) }

dependencies {
    testImplementation("junit:junit:4.13.2")
}
