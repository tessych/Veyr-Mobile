plugins { id("com.android.application") }
android {
    namespace = "tessych.veyr.mobile"
    compileSdk = 36
    defaultConfig {
        applicationId = "tessych.veyr.mobile"
        minSdk = 24
        targetSdk = 36
        versionCode = 19
        versionName = "0.4.4"
    }
    sourceSets["main"].apply {
        assets.srcDir("../build-native/runtime/assets")
        jniLibs.srcDir("../build-native/runtime/lib")
    }
    packaging.jniLibs {
        useLegacyPackaging = true
        keepDebugSymbols.add("**/*.so")
    }
}

val prepareOnline by tasks.registering(Exec::class) {
    workingDir(rootDir)
    commandLine("bash", "prepare-online.sh")
}
tasks.named("preBuild") { dependsOn(prepareOnline) }
