import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "com.alpha.assistant"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.alpha.assistant"
        minSdk = 36
        targetSdk = 37
        ndk { abiFilters += "arm64-v8a" }
        versionCode = 46
        versionName = "0.1.0-alpha.46"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
    packaging { jniLibs { excludes += setOf("lib/armeabi-v7a/**", "lib/x86/**", "lib/x86_64/**") } }
    androidResources {
        noCompress += setOf("litertlm", "glb", "wav", "onnx")
        ignoreAssetsPattern = "!.svn:!.git:!.ds_store:!*.scc:.*:CVS:thumbs.db:picasa.ini:*~"
    }
}
dependencies {
    implementation("org.commonmark:commonmark:0.30.0")
    implementation("org.commonmark:commonmark-ext-gfm-tables:0.30.0")
    implementation("org.commonmark:commonmark-ext-gfm-strikethrough:0.30.0")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.camera:camera-camera2:1.6.2")
    implementation("androidx.camera:camera-lifecycle:1.6.2")
    implementation("androidx.camera:camera-view:1.6.2")
    implementation("androidx.compose.material3:material3:1.5.0-beta02")
    implementation("androidx.navigation3:navigation3-runtime:1.2.0")
    implementation("androidx.navigation3:navigation3-ui:1.2.0")
    implementation("androidx.compose.material3.adaptive:adaptive-navigation3:1.3.0")
    implementation("androidx.window:window:1.5.1")
    implementation("androidx.navigationevent:navigationevent-compose:1.1.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.glance:glance-appwidget:1.2.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("androidx.javascriptengine:javascriptengine:1.1.1")
    implementation("androidx.webkit:webkit:1.14.0")
    implementation("com.google.android.gms:play-services-location:21.3.0")
    implementation("com.google.mlkit:language-id:17.0.6")
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.18.0")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.window:window-testing:1.5.1")
    androidTestImplementation("com.squareup.okhttp3:mockwebserver3:5.5.1")
}

/** The model files in Git LFS: the size and SHA-256 of each. The Silero files come from tools/silero/export.py and fp16.py. */
val modelFiles = mapOf(
    "semantic/embeddinggemma-2-text-270m.litertlm" to (164_626_432L to "2d079ee2f6f066b1f368e8d7c819f55214eaef1d0513b312321901f30ab286fb"),
    "silero/acoustic.onnx" to (31_834_106L to "170cf9a5f10ba92706e183d7ffe68535256b38af55576ea61f2d9e5ab17b3ba0"),
    "silero/vocoder.onnx" to (29_476_683L to "48c5caaf9197358420ce44021811778fecc2cc5889bbfee29d31b741a16c2905"),
    "silero/accentor.bin" to (2_790_608L to "60a1a210127fbdf0c0a6007f6ed71944894d3731b1e76005f967b7948d39036b"),
    "silero/accentor_ngrams.txt" to (1_087_501L to "dc298d0c05a79d4f7d6f013e5093e23d26d154b82409ce274a080c1d448f702b"),
).mapKeys { layout.projectDirectory.file("src/main/assets/${it.key}") }
val verifyModels by tasks.registering {
    inputs.files(modelFiles.keys)
    doLast {
        for ((file, expected) in modelFiles) {
            val model = file.asFile
            check(model.length() == expected.first) { "Invalid size of ${model.name}. Run git lfs pull." }
            val digest = MessageDigest.getInstance("SHA-256")
            model.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count == -1) break
                    digest.update(buffer, 0, count)
                }
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            check(hash == expected.second) { "Invalid checksum of ${model.name}. Run git lfs pull." }
        }
    }
}
tasks.matching { it.name == "preReleaseBuild" }.configureEach { dependsOn(verifyModels) }
