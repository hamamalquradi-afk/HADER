plugins { id("com.android.application") version "8.7.3" }
val spikeEngine = providers.gradleProperty("spikeEngine").orElse("combined").get()
val compact = providers.gradleProperty("spikeCompact").orNull == "true"
val spikeAbi = providers.gradleProperty("spikeAbi").orNull
require(spikeEngine in setOf("combined","pdf","ocr"))
require(spikeAbi == null || spikeAbi in setOf("arm64-v8a","armeabi-v7a","x86","x86_64"))
android {
 namespace="com.hader.spike"; compileSdk=35
 defaultConfig {
  applicationId="com.hader.spike"; minSdk=26; targetSdk=35; versionCode=1; versionName="0.0.1"
  testInstrumentationRunner="androidx.test.runner.AndroidJUnitRunner"
  if(spikeAbi != null) ndk { abiFilters.add(spikeAbi) }
 }
 compileOptions { sourceCompatibility=JavaVersion.VERSION_17; targetCompatibility=JavaVersion.VERSION_17 }
 if(spikeEngine=="pdf")sourceSets.getByName("androidTest").assets.srcDir("build/generated/shared-pdf-assets")
 if(spikeEngine=="combined"){
  sourceSets.getByName("androidTest").java.srcDir("src/ocrTest/java")
  sourceSets.getByName("androidTest").assets.srcDir("build/generated/spike-assets")
 }
 packaging { jniLibs.useLegacyPackaging=compact; resources.excludes += setOf("META-INF/DEPENDENCIES","META-INF/LICENSE","META-INF/LICENSE.txt","META-INF/NOTICE","META-INF/NOTICE.txt","META-INF/versions/**","META-INF/*.SF","META-INF/*.RSA","META-INF/*.DSA") }
}
dependencies {
 if(spikeEngine!="ocr") {
 implementation("com.tom-roush:pdfbox-android:2.0.27.0")
 // The PDFBox Android POM requests old 1.72 crypto dependencies. Evaluate
 // compatibility with updated versions in this isolated harness only.
 implementation("org.bouncycastle:bcprov-jdk15to18:1.87")
 implementation("org.bouncycastle:bcpkix-jdk15to18:1.87")
 implementation("org.bouncycastle:bcutil-jdk15to18:1.87")
 }
 if(spikeEngine!="pdf") implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
 androidTestImplementation("androidx.test:runner:1.6.2")
 androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
