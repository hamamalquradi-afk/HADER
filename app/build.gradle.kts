plugins { id("com.android.application"); id("org.jetbrains.kotlin.android"); id("org.jetbrains.kotlin.kapt") }
android {
    namespace = "com.hader.attendance"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.hader.attendance"; minSdk = 26; targetSdk = 35; versionCode = 4; versionName = "1.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { buildConfig = true }
    // Only the explicitly requested emulator update harness is added to the test APK.
    if (providers.gradleProperty("haderCompactUiQa").orNull == "true") {
        sourceSets.getByName("androidTest").java.srcDir("src/compactUiTest/java")
    }
    if (providers.gradleProperty("haderFridayQa").orNull == "true") {
        sourceSets.getByName("androidTest").java.srcDir("src/fridayQaTest/java")
    }
    if (providers.gradleProperty("haderStableUpdateQa").orNull == "true") {
        sourceSets.getByName("androidTest").java.srcDir("src/stableUpdateTest/java")
    }
}
kapt { arguments { arg("room.schemaLocation", "$projectDir/schemas") } }
dependencies {
    implementation("androidx.room:room-runtime:2.7.2")
    implementation("com.google.zxing:core:3.5.4")
    kapt("androidx.room:room-compiler:2.7.2")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
