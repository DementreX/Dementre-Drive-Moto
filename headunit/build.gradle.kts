import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

val source = file("upstream/app/src/main")
val revision = file("upstream/revision")
check(revision.isFile) { "Run bash ci/prepare-receiver.sh before building Dementre Drive" }
val locales = source.resolve("res").listFiles().orEmpty().filter {
    it.name.startsWith("values-") && it.resolve("strings.xml").isFile
}.map { it.name.removePrefix("values-") }.sorted().joinToString(",")

android {
    namespace = "com.andrerinas.openheadunit"
    compileSdk = 36
    ndkVersion = "29.0.14206865"
    defaultConfig {
        minSdk = 26
        buildConfigField("String", "APPLICATION_ID", "\"drive.dementre\"")
        buildConfigField("String", "VERSION_NAME", "\"${providers.gradleProperty("driveVersionName").get()}\"")
        buildConfigField("int", "VERSION_CODE", providers.gradleProperty("driveVersionCode").get())
        buildConfigField("String", "AVAILABLE_LOCALES", "\"$locales\"")
        buildConfigField("String", "GIT_SHA", "\"${revision.readText().trim().take(12)}\"")
        buildConfigField("String", "FLAVOR", "\"playstore\"")
    }
    buildFeatures { aidl = true; buildConfig = true }
    sourceSets["main"].apply {
        java.srcDirs(source.resolve("java"), "upstream/app/src/playstore/java", "upstream/contract/src/main/java")
        aidl.srcDir(source.resolve("aidl"))
        res.srcDir(source.resolve("res"))
        assets.srcDirs(source.resolve("assets"), "upstream/notices")
        jniLibs.srcDir(source.resolve("jniLibs"))
    }
    externalNativeBuild {
        cmake {
            path = source.resolve("cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    lint {
        disable += setOf("FragmentLiveDataObserve", "FragmentBackPressedCallback", "FragmentAddMenuProvider")
    }
}
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_1_8) } }

dependencies {
    implementation("org.conscrypt:conscrypt-android:2.6.1")
    implementation("org.bouncycastle:bcprov-jdk18on:1.79")
    implementation("com.google.protobuf:protobuf-java:3.25.5")
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("androidx.fragment:fragment-ktx:1.6.2")
    implementation("androidx.media:media:1.6.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("com.google.android.material:material:1.10.0")
    api("androidx.appcompat:appcompat:1.6.1")
    implementation("androidx.startup:startup-runtime:1.1.1")
    implementation("com.google.android.gms:play-services-nearby:19.3.0")
    implementation("androidx.lifecycle:lifecycle-extensions:2.2.0")
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.6.2")
    implementation("androidx.multidex:multidex:2.0.1")
    implementation("androidx.navigation:navigation-fragment-ktx:2.3.5")
    implementation("androidx.navigation:navigation-ui-ktx:2.3.5")
    implementation("com.linkedin.dexmaker:dexmaker:2.28.3")
    implementation("com.github.bumptech.glide:glide:4.16.0")
    implementation("com.google.zxing:core:3.5.3")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    implementation("com.github.topjohnwu.libsu:core:6.0.0")
}
