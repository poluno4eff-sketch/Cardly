import java.io.File

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val cardlyStorePath = System.getenv("CARDLY_KEYSTORE_FILE")
val cardlyStorePassword = System.getenv("CARDLY_KEYSTORE_PASSWORD") ?: providers.gradleProperty("cardlyKeystorePassword").orNull
val cardlyKeyAlias = System.getenv("CARDLY_KEY_ALIAS") ?: providers.gradleProperty("cardlyKeyAlias").orNull
val cardlyKeyPassword = System.getenv("CARDLY_KEY_PASSWORD") ?: providers.gradleProperty("cardlyKeyPassword").orNull
val cardlyStoreFile = cardlyStorePath?.let { rootProject.file(it) }
val cardlyCanSign = cardlyStoreFile?.isFile == true && listOf(cardlyStorePassword, cardlyKeyAlias, cardlyKeyPassword).all { !it.isNullOrBlank() }

android {
    namespace = "ru.cardly.mobile"
    compileSdk = 36

    defaultConfig {
        applicationId = "ru.cardly.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 18
        versionName = "0.4.3"
        buildConfigField("boolean", "PUBLIC_EDITION", "true")
        // Распознавание визиток (Tesseract) содержит нативный код.
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    androidResources {
        localeFilters += setOf("ru", "en")
        noCompress += "apk"
    }

    signingConfigs {
        create("cardlyBeta") {
            storeFile = cardlyStoreFile
            storePassword = cardlyStorePassword
            keyAlias = cardlyKeyAlias
            keyPassword = cardlyKeyPassword
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (cardlyCanSign) signingConfigs.getByName("cardlyBeta") else null
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

abstract class EmbedWearApkTask : org.gradle.api.DefaultTask() {
    @get:org.gradle.api.tasks.InputFile
    abstract val sourceApk: org.gradle.api.file.RegularFileProperty

    @get:org.gradle.api.tasks.OutputDirectory
    abstract val outputDir: org.gradle.api.file.DirectoryProperty

    @org.gradle.api.tasks.TaskAction
    fun copyApk() {
        val src = sourceApk.get().asFile
        if (!src.isFile || src.length() == 0L) {
            throw org.gradle.api.GradleException("Не найден собранный wear-release.apk для встраивания")
        }
        val outDir = outputDir.get().asFile
        outDir.mkdirs()
        src.copyTo(File(outDir, "cardly-watch.apk"), overwrite = true)
    }
}

val embedWearApk = tasks.register<EmbedWearApkTask>("embedWearApk") {
    dependsOn(":wear:assembleRelease")
    sourceApk.set(rootProject.layout.projectDirectory.file("wear/build/outputs/apk/release/wear-release.apk"))
    outputDir.set(layout.buildDirectory.dir("generated/publicReleaseAssets"))
}

androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(
            embedWearApk,
            EmbedWearApkTask::outputDir,
        )
    }
}

dependencies {
    implementation("androidx.work:work-runtime:2.11.2")
    testImplementation("junit:junit:4.13.2")
    implementation(project(":core:model"))
    implementation(project(":core:data"))
    implementation(project(":core:barcode"))
    implementation(project(":core:sync"))

    val composeBom = platform("androidx.compose:compose-bom:2026.06.00")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.18.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
    implementation("com.google.android.gms:play-services-mlkit-barcode-scanning:18.3.1")
    implementation("com.google.android.gms:play-services-wearable:20.0.1")
    implementation("com.google.android.gms:play-services-mlkit-document-scanner:16.0.0-beta1")
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
}
