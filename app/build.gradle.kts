import java.io.File
import java.util.Base64

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.protobuf")
}
android {
    namespace = "com.almaghribisystems.spectra"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.almaghribisystems.spectra"
        minSdk = 26
        targetSdk = 35
        versionCode = 10
        versionName = "1.0.9"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    packaging { resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" } }
}

val generateManropeFont by tasks.registering {
    val source = layout.projectDirectory.file("src/main/fontassets/manrope.ttf.base64")
    val output = layout.buildDirectory.dir("generated/res/fontassets")
    inputs.file(source)
    outputs.dir(output)
    doLast {
        val fontDir = output.get().dir("font").asFile
        fontDir.mkdirs()
        val encoded = source.asFile.readText()
        File(fontDir, "manrope.ttf").writeBytes(
            Base64.getMimeDecoder().decode(encoded)
        )
    }
}

android.sourceSets.getByName("main").res.srcDir(layout.buildDirectory.dir("generated/res/fontassets"))
tasks.named("preBuild").configure { dependsOn(generateManropeFont) }

// Decode owner-provided brand artwork at build time, not on the device.
val generateSpectraBrandArt by tasks.registering {
    val source = layout.projectDirectory.dir("src/main/brandassets")
    val output = layout.buildDirectory.dir("generated/res/brandassets")
    val names = listOf("spectra_brand_icon", "spectra_adaptive_icon")
    inputs.files(names.map { source.file("$it.webp.base64").asFile })
    outputs.dir(output)
    doLast {
        val drawableDir = output.get().dir("drawable-nodpi").asFile
        drawableDir.mkdirs()
        names.forEach { name ->
            val encoded = source.file("$name.webp.base64").asFile.readText()
            File(drawableDir, "$name.webp").writeBytes(Base64.getMimeDecoder().decode(encoded))
        }
    }
}
android.sourceSets.getByName("main").res.srcDir(layout.buildDirectory.dir("generated/res/brandassets"))
tasks.named("preBuild").configure { dependsOn(generateSpectraBrandArt) }

protobuf {
    protoc { artifact = "com.google.protobuf:protoc:3.25.5" }
    generateProtoTasks {
        all().configureEach {
            builtins {
                create("java") { option("lite") }
            }
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.03.00")
    implementation(composeBom)
    androidTestImplementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.navigation:navigation-compose:2.8.9")
    implementation("com.google.android.gms:play-services-cast-framework:22.3.0")
    implementation("com.google.protobuf:protobuf-javalite:3.25.5")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // ADB transport for Fire TV devices where the user explicitly enables and authorizes network debugging.
    implementation("dev.mobile:dadb:2.0.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
