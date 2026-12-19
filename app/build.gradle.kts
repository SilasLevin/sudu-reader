import java.io.File
import java.io.FileOutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.testing.Test
import org.gradle.process.CommandLineArgumentProvider

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

abstract class PackageStarterBooksTask : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun packageBooks() {
        val srcRoot = sourceDir.get().asFile
        val outBooksDir = File(outputDir.get().asFile, "starter_books").apply { mkdirs() }
        val locales = listOf("zh", "en")

        for (locale in locales) {
            val localeDir = File(srcRoot, locale)
            require(localeDir.isDirectory) {
                "Starter book source directory missing: ${localeDir.absolutePath}"
            }
            val mimetypeFile = File(localeDir, "mimetype")
            require(mimetypeFile.isFile) {
                "Starter book missing required mimetype file: ${mimetypeFile.absolutePath}"
            }

            val epubFile = File(outBooksDir, "starter_guide_$locale.epub")
            packDeterministicEpub(localeDir, mimetypeFile, epubFile)
        }
    }

    private fun packDeterministicEpub(rootDir: File, mimetypeFile: File, targetEpub: File) {
        val fixedTimestampMs = 1_767_225_600_000L // 2026-01-01T00:00:00Z
        val mimetypeBytes = mimetypeFile.readText(Charsets.UTF_8).trim().toByteArray(Charsets.US_ASCII)

        ZipOutputStream(FileOutputStream(targetEpub)).use { zos ->
            // EPUB specification requires 'mimetype' to be the very first entry and uncompressed (STORED).
            val crc = CRC32().apply { update(mimetypeBytes) }
            val mimeEntry = ZipEntry("mimetype").apply {
                method = ZipEntry.STORED
                size = mimetypeBytes.size.toLong()
                compressedSize = mimetypeBytes.size.toLong()
                this.crc = crc.value
                time = fixedTimestampMs
            }
            zos.putNextEntry(mimeEntry)
            zos.write(mimetypeBytes)
            zos.closeEntry()

            val otherFiles = rootDir.walkTopDown()
                .filter { it.isFile && it != mimetypeFile }
                .sortedBy { it.relativeTo(rootDir).invariantSeparatorsPath }
                .toList()

            for (file in otherFiles) {
                val entryName = file.relativeTo(rootDir).invariantSeparatorsPath
                val entry = ZipEntry(entryName).apply {
                    method = ZipEntry.DEFLATED
                    time = fixedTimestampMs
                }
                zos.putNextEntry(entry)
                file.inputStream().use { input -> input.copyTo(zos) }
                zos.closeEntry()
            }
        }
    }
}

android {
    namespace = "com.sudu.reader"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.sudu.reader"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"

        // Single source of truth for the public GitHub repository URLs shown in the app
        // (Plugin Manager community directory, AI prompt & Settings About card).
        buildConfigField(
            "String",
            "REPO_URL",
            "\"https://github.com/SilasLevin/sudu-reader\""
        )
        buildConfigField(
            "String",
            "PLUGIN_DIRECTORY_URL",
            "\"https://github.com/SilasLevin/sudu-reader/discussions/categories/plugins\""
        )
        buildConfigField(
            "String",
            "ISSUE_REPORT_URL",
            "\"https://github.com/SilasLevin/sudu-reader/issues/new/choose\""
        )

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            // Keep full host ABI (pluginapi, Kotlin, Coroutines, Compose, Material3, Extended Icons)
            // intact so third-party .suduplugin packages can call any host Compose/SDK API safely.
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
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
        buildConfig = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

androidComponents {
    onVariants { variant ->
        val variantCap = variant.name.replaceFirstChar { it.uppercase() }
        val starterBooksTask = tasks.register<PackageStarterBooksTask>("package${variantCap}StarterBooks") {
            sourceDir.set(layout.projectDirectory.dir("src/main/starter-book"))
        }
        variant.sources.assets?.addGeneratedSourceDirectory(
            starterBooksTask,
            PackageStarterBooksTask::outputDir
        )
        tasks.matching { it.name == "test${variantCap}UnitTest" }.configureEach {
            dependsOn(starterBooksTask)
            if (this is Test) {
                val outDirProp = starterBooksTask.flatMap { it.outputDir }
                jvmArgumentProviders.add(
                    CommandLineArgumentProvider {
                        listOf("-Dsudu.starterBooksDir=${outDirProp.get().asFile.absolutePath}")
                    }
                )
            }
        }
    }
}

dependencies {
    implementation(project(":plugin-api"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)

    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    debugImplementation(libs.androidx.compose.ui.tooling)
}
