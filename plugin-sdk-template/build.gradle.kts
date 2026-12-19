import java.io.File
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

plugins {
    id("com.android.library") version "8.7.3"
    id("org.jetbrains.kotlin.android") version "2.0.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21"
}

// ============================================================================
// 1. Plugin Metadata (Edit this section for your plugin!)
// ============================================================================
val suduPluginId = "example.eink-theme"
val suduPluginName = "E-Ink Crisp Theme"
val suduPluginSummary = "High-contrast black-on-white E-Ink palette with optional asset-driven text cleanup."
val suduPluginVersion = "1.0.0"
val suduPluginVersionCode = 1
val suduPluginAuthor = "SuDu Community"
val suduPluginCategory = "APPEARANCE" // READING_TOOL | COMIC_MEDIA | READING_MODE | BOOK_FORMAT | APPEARANCE | BOOKSHELF
val suduPluginCapabilities = listOf("Theme", "Content Cleanup")
val suduPluginEntryClass = "com.example.sudu.eink.EinkThemeSamplePlugin"
val suduPluginLocalesJson = """
    {
      "zh": {
        "name": "墨水屏高对比主题",
        "summary": "纯白底纯黑字高对比主题，并附带基于内置规则资产的可选正文净化。",
        "capabilities": ["阅读主题", "正文净化"]
      }
    }
""".trimIndent()

// Locked host ABI versions matching SuDu 1.0.0 (do not change unless upgrading target SuDu host).
val hostPluginApiVersion = 1
val hostComposeAbi = "kotlin-2.0.21-compose-2024.12.01"

android {
    namespace = "com.example.sudu.eink"
    compileSdk = 35

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

// Dependencies placed into `bundleIntoDex` are compiled into the plugin's own classes.dex.
// Host-provided dependencies MUST stay `compileOnly` to keep .suduplugin tiny and ABI-safe.
val bundleIntoDex: Configuration by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
}

dependencies {
    // Host-provided SuDu Plugin API + AndroidX / Compose / Coroutines (compileOnly — provided by host at runtime!)
    // Local dev: run `../gradlew :plugin-api:publishToMavenLocal` once.
    // Standalone repo: replace with JitPack coordinate `com.github.SilasLevin.sudu-reader:plugin-api:v1.0.0`
    // or drop `plugin-api-1.0.0.aar` from GitHub Releases into `libs/`:
    // compileOnly(files("libs/plugin-api-1.0.0.aar"))
    compileOnly("com.sudu.reader:plugin-api:1.0.0")
    compileOnly("androidx.core:core-ktx:1.15.0")
    compileOnly("androidx.collection:collection:1.4.4")
    compileOnly("androidx.activity:activity-compose:1.9.3")
    compileOnly("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    compileOnly("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    compileOnly("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    compileOnly(platform("androidx.compose:compose-bom:2024.12.01"))
    compileOnly("androidx.compose.foundation:foundation")
    compileOnly("androidx.compose.ui:ui")
    compileOnly("androidx.compose.ui:ui-graphics")
    compileOnly("androidx.compose.material3:material3")
    compileOnly("androidx.compose.material:material-icons-extended")
    compileOnly("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Add pure-Kotlin/Java third-party libraries for your plugin using BOTH lines below:
    // implementation("org.commonmark:commonmark:0.22.0")
    // bundleIntoDex("org.commonmark:commonmark:0.22.0")

    // Unit tests run on JVM with full compileOnly libraries available on test classpath
    testImplementation("junit:junit:4.13.2")
    testImplementation(platform("androidx.compose:compose-bom:2024.12.01"))
    testImplementation("com.sudu.reader:plugin-api:1.0.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}

// ============================================================================
// 2. Key Generation Task: ./gradlew generatePluginKey
// ============================================================================
tasks.register("generatePluginKey") {
    group = "sudu plugin"
    description = "Generates an ECDSA (NIST P-256) developer signing key pair for signing .suduplugin packages."

    doLast {
        val keysDir = layout.projectDirectory.dir("signing").asFile
        keysDir.mkdirs()
        val privFile = File(keysDir, "plugin-private.p8")
        val pubFile = File(keysDir, "plugin-public.pub")
        if (privFile.exists() || pubFile.exists()) {
            throw GradleException("Signing key already exists in ${keysDir.absolutePath}. Delete it first to regenerate.")
        }

        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec("secp256r1"))
        val kp = kpg.generateKeyPair()

        val encoder = Base64.getMimeEncoder(64, byteArrayOf('\n'.code.toByte()))
        privFile.writeText(
            "-----BEGIN PRIVATE KEY-----\n${encoder.encodeToString(kp.private.encoded)}\n-----END PRIVATE KEY-----\n",
            Charsets.US_ASCII
        )
        pubFile.writeText(
            "-----BEGIN PUBLIC KEY-----\n${encoder.encodeToString(kp.public.encoded)}\n-----END PUBLIC KEY-----\n",
            Charsets.US_ASCII
        )

        val digest = MessageDigest.getInstance("SHA-256").digest(kp.public.encoded)
        val fp = digest.joinToString("") { "%02X".format(it) }.take(16).chunked(2).joinToString(":")

        println("Generated ECDSA P-256 signing key pair:")
        println("  Private key (KEEP SECRET, do NOT commit!): ${privFile.absolutePath}")
        println("  Public key:                                ${pubFile.absolutePath}")
        println("  TOFU Fingerprint:                          $fp")
        println("Pass `-PsuduSigningKey=${privFile.absolutePath}` to `./gradlew packageSuduPlugin` to sign your package.")
    }
}

// ============================================================================
// 3. One-Command Packaging Task: ./gradlew packageSuduPlugin
// ============================================================================
tasks.register("packageSuduPlugin") {
    group = "sudu plugin"
    description = "Compiles plugin bytecode to DEX, embeds assets/manifest, optionally signs, and outputs a .suduplugin archive."

    dependsOn("bundleLibRuntimeToJarRelease")

    doLast {
        val sdkDir = android.sdkDirectory
        val buildToolsDir = File(sdkDir, "build-tools")
        val latestBuildTools = buildToolsDir.listFiles()
            ?.filter { it.isDirectory }
            ?.sortedByDescending { it.name }
            ?.firstOrNull()
            ?: throw GradleException("No Android SDK build-tools found under ${buildToolsDir.absolutePath}")

        val isWindows = System.getProperty("os.name").lowercase().contains("win")
        val d8Executable = File(latestBuildTools, if (isWindows) "d8.bat" else "d8")
        if (!d8Executable.exists()) {
            throw GradleException("d8 tool not found at ${d8Executable.absolutePath}")
        }

        val androidJar = File(sdkDir, "platforms/android-${android.compileSdk}/android.jar")
        if (!androidJar.exists()) {
            throw GradleException("android.jar not found at ${androidJar.absolutePath}")
        }

        val classesJar = layout.buildDirectory
            .file("intermediates/runtime_library_classes_jar/release/bundleLibRuntimeToJarRelease/classes.jar")
            .get().asFile
        if (!classesJar.exists()) {
            throw GradleException("Compiled plugin classes.jar not found at ${classesJar.absolutePath}")
        }

        val dexOutDir = layout.buildDirectory.dir("intermediates/sudu_dex").get().asFile
        dexOutDir.deleteRecursively()
        dexOutDir.mkdirs()

        // Collect compileOnly classpath jars so d8 can desugar lambdas/default methods accurately.
        val compileClasspathJars = configurations.getByName("releaseCompileClasspath")
            .resolve()
            .filter { it.extension.equals("jar", ignoreCase = true) }

        val inputJars = buildList {
            add(classesJar)
            addAll(bundleIntoDex.resolve().filter { it.extension.equals("jar", ignoreCase = true) })
        }

        val d8Args = mutableListOf(
            d8Executable.absolutePath,
            "--release",
            "--min-api", "26",
            "--lib", androidJar.absolutePath,
            "--output", dexOutDir.absolutePath
        )
        compileClasspathJars.forEach { jar ->
            d8Args.add("--classpath")
            d8Args.add(jar.absolutePath)
        }
        inputJars.forEach { jar ->
            d8Args.add(jar.absolutePath)
        }

        val proc = ProcessBuilder(d8Args)
            .redirectErrorStream(true)
            .start()
        val d8Output = proc.inputStream.bufferedReader().readText()
        val exitCode = proc.waitFor()
        if (exitCode != 0) {
            throw GradleException("d8 failed (exit=$exitCode):\n$d8Output")
        }

        val dexFiles = dexOutDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".dex") }
            ?.sortedBy { it.name }
            .orEmpty()
        if (dexFiles.none { it.name == "classes.dex" }) {
            throw GradleException("d8 produced no classes.dex in ${dexOutDir.absolutePath}")
        }

        fun jsonEscape(s: String): String = buildString {
            for (ch in s) {
                when (ch) {
                    '"' -> append("\\\"")
                    '\\' -> append("\\\\")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> append(ch)
                }
            }
        }

        val capsJson = suduPluginCapabilities.joinToString(", ") { "\"${jsonEscape(it)}\"" }
        val manifestJson = """
            {
              "schemaVersion": 1,
              "id": "${jsonEscape(suduPluginId)}",
              "name": "${jsonEscape(suduPluginName)}",
              "summary": "${jsonEscape(suduPluginSummary)}",
              "version": "${jsonEscape(suduPluginVersion)}",
              "versionCode": $suduPluginVersionCode,
              "author": "${jsonEscape(suduPluginAuthor)}",
              "category": "${jsonEscape(suduPluginCategory)}",
              "capabilities": [$capsJson],
              "entryClass": "${jsonEscape(suduPluginEntryClass)}",
              "pluginApiVersion": $hostPluginApiVersion,
              "targetComposeAbi": "${jsonEscape(hostComposeAbi)}",
              "locales": $suduPluginLocalesJson
            }
        """.trimIndent() + "\n"

        val entries = linkedMapOf<String, ByteArray>()
        entries["manifest.json"] = manifestJson.toByteArray(Charsets.UTF_8)
        for (dex in dexFiles) {
            entries[dex.name] = dex.readBytes()
        }

        val pluginAssetsDir = layout.projectDirectory.dir("src/main/pluginAssets").asFile
        if (pluginAssetsDir.exists() && pluginAssetsDir.isDirectory) {
            val rootCanonical = pluginAssetsDir.canonicalPath
            pluginAssetsDir.walkTopDown()
                .filter { it.isFile }
                .sortedBy { it.canonicalPath }
                .forEach { file ->
                    val rel = file.canonicalPath
                        .removePrefix(rootCanonical + File.separator)
                        .replace(File.separatorChar, '/')
                    entries["assets/$rel"] = file.readBytes()
                }
        }

        // Optional ECDSA P-256 signing via `-PsuduSigningKey=<path>` or `signing.properties`
        val signingKeyPath = (findProperty("suduSigningKey") as? String)
            ?: file("signing.properties").takeIf { it.exists() }?.let { propFile ->
                Properties().apply { propFile.inputStream().use { load(it) } }.getProperty("privateKeyPath")
            }

        var signed = false
        if (!signingKeyPath.isNullOrBlank()) {
            val privFile = file(signingKeyPath)
            val pubFile = file(
                (findProperty("suduSigningPub") as? String)
                    ?: privFile.absolutePath.replace("private.p8", "public.pub")
            )
            if (!privFile.exists() || !pubFile.exists()) {
                throw GradleException(
                    "Signing key files not found: private=${privFile.absolutePath}, public=${pubFile.absolutePath}"
                )
            }

            val privateKey = decodePrivateKeyPem(privFile.readBytes())
            val publicKey = decodePublicKeyPem(pubFile.readBytes())

            val digestSb = StringBuilder()
            for ((path, content) in entries.toSortedMap()) {
                val hash = MessageDigest.getInstance("SHA-256").digest(content)
                    .joinToString("") { "%02x".format(it) }
                digestSb.append(hash).append("  ").append(path).append('\n')
            }
            val digestManifestBytes = digestSb.toString().toByteArray(Charsets.UTF_8)

            val signer = Signature.getInstance("SHA256withECDSA")
            signer.initSign(privateKey)
            signer.update(digestManifestBytes)
            val sigBytes = signer.sign()

            val pubPem = "-----BEGIN PUBLIC KEY-----\n" +
                Base64.getMimeEncoder(64, byteArrayOf('\n'.code.toByte())).encodeToString(publicKey.encoded) +
                "\n-----END PUBLIC KEY-----\n"

            entries["META-INF/manifest.sha256"] = digestManifestBytes
            entries["META-INF/signer.pub"] = pubPem.toByteArray(Charsets.US_ASCII)
            entries["META-INF/signature.sig"] = sigBytes
            signed = true
        }

        val outDir = layout.buildDirectory.dir("outputs/suduplugin").get().asFile
        outDir.mkdirs()
        val suffix = if (signed) "-signed" else ""
        val outFile = File(outDir, "$suduPluginId-$suduPluginVersion$suffix.suduplugin")

        ZipOutputStream(outFile.outputStream().buffered()).use { zos ->
            for ((path, content) in entries.toSortedMap()) {
                zos.putNextEntry(ZipEntry(path))
                zos.write(content)
                zos.closeEntry()
            }
        }

        println("Built SuDu plugin package (${if (signed) "SIGNED" else "UNSIGNED"}):")
        println("  -> ${outFile.absolutePath} (${outFile.length()} bytes)")
    }
}

fun decodePrivateKeyPem(raw: ByteArray): PrivateKey {
    val cleaned = raw.toString(Charsets.US_ASCII)
        .lineSequence()
        .filterNot { it.startsWith("-----") }
        .joinToString("")
        .replace(Regex("\\s+"), "")
    val spec = PKCS8EncodedKeySpec(Base64.getDecoder().decode(cleaned))
    return KeyFactory.getInstance("EC").generatePrivate(spec)
}

fun decodePublicKeyPem(raw: ByteArray): PublicKey {
    val cleaned = raw.toString(Charsets.US_ASCII)
        .lineSequence()
        .filterNot { it.startsWith("-----") }
        .joinToString("")
        .replace(Regex("\\s+"), "")
    val spec = X509EncodedKeySpec(Base64.getDecoder().decode(cleaned))
    return KeyFactory.getInstance("EC").generatePublic(spec)
}
