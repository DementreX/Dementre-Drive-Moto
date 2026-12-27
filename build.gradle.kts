plugins {
    id("com.android.application") version "8.7.3"
    id("com.android.library") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21"
}
android {
    kotlinOptions { jvmTarget = "1.8" }
    namespace = "drive.dementre"
    compileSdk = 36
    defaultConfig {
        applicationId = "drive.dementre"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        minSdk = 26
        targetSdk = 35
        versionCode = providers.gradleProperty("driveVersionCode").get().toInt()
        versionName = providers.gradleProperty("driveVersionName").get()
    }
    sourceSets["androidTest"].assets.srcDir(layout.buildDirectory.dir("upgrade-fixtures"))
    buildFeatures { compose = true; buildConfig = true }
    packaging.resources.excludes += setOf("META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/ASL2.0", "META-INF/versions/*/OSGI-INF/MANIFEST.MF")
}
dependencies {
    implementation(project(":headunit"))
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4:1.7.8")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.media:media:1.6.0")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
    testImplementation("junit:junit:4.13.2")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.material3:material3:1.3.2")
}
