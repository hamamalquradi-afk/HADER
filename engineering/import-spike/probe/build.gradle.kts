plugins { id("com.android.application") version "8.7.3" }
android {
 namespace="com.hader.spike"; compileSdk=35
 defaultConfig {
  applicationId="com.hader.spike"; minSdk=26; targetSdk=35; versionCode=1; versionName="0.0.1"
  testInstrumentationRunner="androidx.test.runner.AndroidJUnitRunner"
 }
 compileOptions { sourceCompatibility=JavaVersion.VERSION_17; targetCompatibility=JavaVersion.VERSION_17 }
 sourceSets.getByName("androidTest").assets.srcDir("build/generated/spike-assets")
 packaging { resources.excludes += setOf("META-INF/DEPENDENCIES","META-INF/LICENSE","META-INF/LICENSE.txt","META-INF/NOTICE","META-INF/NOTICE.txt","META-INF/versions/**","META-INF/*.SF","META-INF/*.RSA","META-INF/*.DSA") }
}
dependencies {
 implementation("com.tom-roush:pdfbox-android:2.0.27.0")
 // The PDFBox Android POM requests old 1.72 crypto dependencies. Evaluate
 // compatibility with updated versions in this isolated harness only.
 implementation("org.bouncycastle:bcprov-jdk15to18:1.87")
 implementation("org.bouncycastle:bcpkix-jdk15to18:1.87")
 implementation("org.bouncycastle:bcutil-jdk15to18:1.87")
 implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
 androidTestImplementation("androidx.test:runner:1.6.2")
 androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
