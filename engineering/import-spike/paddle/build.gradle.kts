plugins { id("com.android.application") version "8.7.3" }
android {
 namespace="com.hader.paddleprobe"; compileSdk=35
 defaultConfig {
  applicationId="com.hader.paddleprobe"; minSdk=26; targetSdk=35; versionCode=1; versionName="0.0.1"
  testInstrumentationRunner="androidx.test.runner.AndroidJUnitRunner"
 }
 compileOptions { sourceCompatibility=JavaVersion.VERSION_17; targetCompatibility=JavaVersion.VERSION_17 }
 sourceSets.getByName("androidTest").assets.srcDir("build/generated/model-assets")
}
dependencies {
 implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
 androidTestImplementation("androidx.test:runner:1.6.2")
 androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
