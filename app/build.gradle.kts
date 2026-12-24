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
        versionCode = 63
        versionName = "0.1.0-alpha.63"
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
    implementation(project(":generated-controls"))
    implementation("org.commonmark:commonmark:0.30.0")
    implementation("org.commonmark:commonmark-ext-gfm-tables:0.30.0")
    implementation("org.commonmark:commonmark-ext-gfm-strikethrough:0.30.0")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("com.google.crypto.tink:tink-android:1.24.0")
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
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.18.0")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.window:window-testing:1.5.1")
    androidTestImplementation("com.squareup.okhttp3:mockwebserver3:5.5.1")
    androidTestImplementation("com.squareup.okhttp3:okhttp-tls:5.5.1")
}

/**
 * The model files in Git LFS: the size and SHA-256 of each. The Silero files come from tools/silero/export.py and fp16.py. The GigaAM
 * graphs and tokens.txt are the sherpa-onnx build sherpa-onnx-nemo-transducer-punct-giga-am-v4-ru-en-2026-11-28, features.onnx comes
 * from tools/gigaam/features.py, and vad/silero_vad.onnx is the file of the silero-vad repository.
 */
val modelFiles = mapOf(
    "semantic/embeddinggemma-2-text-270m.litertlm" to (164_626_432L to "2d079ee2f6f066b1f368e8d7c819f55214eaef1d0513b312321901f30ab286fb"),
    "silero/acoustic.onnx" to (31_834_106L to "170cf9a5f10ba92706e183d7ffe68535256b38af55576ea61f2d9e5ab17b3ba0"),
    "silero/vocoder.onnx" to (29_476_683L to "48c5caaf9197358420ce44021811778fecc2cc5889bbfee29d31b741a16c2905"),
    "silero/accentor.bin" to (2_790_608L to "60a1a210127fbdf0c0a6007f6ed71944894d3731b1e76005f967b7948d39036b"),
    "silero/accentor_ngrams.txt" to (1_087_501L to "dc298d0c05a79d4f7d6f013e5093e23d26d154b82409ce274a080c1d448f702b"),
    "gigaam/encoder.int8.onnx" to (240_077_125L to "fb46dc31e87e4984dae9a2505dceb2cb9bf7b45dc12992dd09425dc0a773ce9d"),
    "gigaam/decoder.onnx" to (4_600_143L to "af4b2b18119edd8886f7f1707e425fdf6d33b04fecee10694946c097b75073d2"),
    "gigaam/joiner.onnx" to (2_712_927L to "5dd00da87105cefba92ee239a04d6e1fdb8b22c3e8240223aa435da732828aee"),
    "gigaam/tokens.txt" to (9_982L to "4af4f59269ff664ea6a55838b12fa0cb5e07bd5e019202b4d38b3fbc9275e923"),
    "gigaam/features.onnx" to (695_117L to "f6f070c0c6c9cc6ffe35088b900e8b7b0e4e121897c4f2c2d567d3911033137e"),
    "vad/silero_vad.onnx" to (2_204_103L to "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31"),
    // The local decision model (tools/decisions/MODEL_JSON.md): the trained graph of round 9 (4-bit weight blocks, id map and per-class scale
    // inside) and the unchanged tokenizer.json of jhu-clsp/mmBERT-small.
    "decisions/model.q4.onnx" to (39_642_750L to "144a38fffca1dcbc946b87ce2dd1c9eb4292050b078f999a39ca0be52f40c70e"),
    "decisions/tokenizer.json" to (17_525_329L to "197d4cc5406ee12cc50c8b5511f2393cc32d9db321545979ce041c1199178356"),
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
