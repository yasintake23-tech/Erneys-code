plugins {
    id("com.android.application") version "8.9.3"
    kotlin("android") version "2.1.21"
    kotlin("plugin.compose") version "2.1.21"
    kotlin("plugin.serialization") version "2.1.21"
    kotlin("kapt") version "2.1.21"
}
val persistentSigning = providers.environmentVariable("ERNEYS_SIGNING_STORE").orNull

android {
    namespace = "com.erneys.code"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.erneys.code"
        minSdk = 29
        targetSdk = 35
        versionCode = providers.environmentVariable("ERNEYS_VERSION_CODE").orNull?.toInt() ?: 7
        versionName = "1.4.2"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        javaCompileOptions {
            annotationProcessorOptions {
                arguments["room.schemaLocation"] = "$projectDir/schemas"
            }
        }
    }
    if (!persistentSigning.isNullOrBlank()) {
        signingConfigs.named("debug") {
            storeFile = file(persistentSigning)
            storePassword = providers.environmentVariable("ERNEYS_SIGNING_STORE_PASSWORD").get()
            keyAlias = providers.environmentVariable("ERNEYS_SIGNING_KEY_ALIAS").get()
            keyPassword = providers.environmentVariable("ERNEYS_SIGNING_KEY_PASSWORD").get()
        }
        buildTypes.named("release") { signingConfig = signingConfigs.getByName("debug") }
    }
    buildFeatures { compose = true }
    sourceSets.getByName("main").assets.srcDir(rootProject.file("native/licenses"))
    sourceSets.getByName("androidTest").assets.srcDir(file("schemas"))
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging.jniLibs.useLegacyPackaging = true
    // JSch and JSpecify share this JVM OSGi descriptor; Android does not load it.
    packaging.resources.excludes += setOf("META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/DEPENDENCIES",
        "META-INF/versions/9/OSGI-INF/MANIFEST.MF")
    lint { abortOnError = true }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.04.01"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.room:room-runtime:2.7.1")
    implementation("androidx.room:room-ktx:2.7.1")
    kapt("androidx.room:room-compiler:2.7.1")
    implementation("androidx.datastore:datastore-preferences:1.1.4")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.knuddels:jtokkit:1.1.0")
    implementation("com.itsaky.androidide.treesitter:android-tree-sitter:4.2.0")
    implementation("com.itsaky.androidide.treesitter:tree-sitter-kotlin:4.2.0")
    implementation("com.itsaky.androidide.treesitter:tree-sitter-java:4.2.0")
    implementation("com.itsaky.androidide.treesitter:tree-sitter-python:4.2.0")
    implementation("org.jsoup:jsoup:1.18.3")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
    implementation("org.eclipse.jgit:org.eclipse.jgit:6.10.0.202406032230-r")
    implementation("com.github.mwiede:jsch:2.28.5")
    implementation("io.github.Rosemoe.sora-editor:editor:0.23.6")
    implementation("io.github.Rosemoe.sora-editor:language-textmate:0.23.6")
    implementation("io.noties.markwon:core:4.6.2")
    implementation("io.noties.markwon:ext-tables:4.6.2")
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    androidTestImplementation(platform("androidx.compose:compose-bom:2025.04.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    androidTestImplementation("com.squareup.okhttp3:okhttp-tls:4.12.0")
}
