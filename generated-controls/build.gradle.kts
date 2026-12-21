plugins { id("com.android.library") }

// A generated app chooses its own control language independently of the Alphy interface.
android {
    namespace = "com.alpha.assistant.controls"
    compileSdk = 37
    defaultConfig { minSdk = 36 }
}
