plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

// Original 2.0.1 signing material is supplied only through the local process
// environment or the user-level ~/.gradle/gradle.properties. No keystore path
// or password is written into the repository.
fun releaseSigningProperty(name: String) = providers.environmentVariable(name)
    .orElse(providers.gradleProperty(name))
    .orNull
val releaseStorePath = releaseSigningProperty("NPUCOURSE_RELEASE_STORE_FILE")
val releaseStorePassword = releaseSigningProperty("NPUCOURSE_RELEASE_STORE_PASSWORD")
val releaseKeyAlias = releaseSigningProperty("NPUCOURSE_RELEASE_KEY_ALIAS")
val releaseKeyPassword = releaseSigningProperty("NPUCOURSE_RELEASE_KEY_PASSWORD")
val hasReleaseSigning = listOf(
    releaseStorePath,
    releaseStorePassword,
    releaseKeyAlias,
    releaseKeyPassword
).all { !it.isNullOrBlank() }
val hasPartialReleaseSigning = listOf(
    releaseStorePath,
    releaseStorePassword,
    releaseKeyAlias,
    releaseKeyPassword
).any { !it.isNullOrBlank() } && !hasReleaseSigning
check(!hasPartialReleaseSigning) {
    "Release signing requires store file, store password, key alias, and key password"
}

val releaseAbi = providers.gradleProperty("releaseAbi").orNull
require(releaseAbi == null || releaseAbi in setOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")) {
    "releaseAbi must be a supported Android ABI"
}
val compactParcelOcr = providers.gradleProperty("compactParcelOcr")
    .map(String::toBooleanStrict).orElse(false).get()

android {
    namespace = "com.example.npucourse"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.example.npucourse"
        minSdk = 26
        targetSdk = 36
        versionCode = 11
        versionName = "3.4.2"
        manifestPlaceholders["parcelOcrDependencies"] = ""
        buildConfigField("boolean", "COMPACT_PARCEL_OCR", "false")
        val groupServiceUrl = providers.gradleProperty("groupServiceUrl")
            .orElse("https://ca-npucourse-groups.icyfield-b7bbeb88.polandcentral.azurecontainerapps.io").get()
        require(groupServiceUrl.isEmpty() || groupServiceUrl.matches(Regex("https://[a-zA-Z0-9.-]+"))) {
            "groupServiceUrl must be an HTTPS origin"
        }
        buildConfigField("String", "GROUP_SERVICE_URL", "\"$groupServiceUrl\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(requireNotNull(releaseStorePath))
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.findByName("release")
            releaseAbi?.let { abi -> ndk { abiFilters.add(abi) } }
            if (compactParcelOcr) {
                manifestPlaceholders["parcelOcrDependencies"] = "ocr_chinese"
                buildConfigField("boolean", "COMPACT_PARCEL_OCR", "true")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            applicationIdSuffix = ".debug"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    sourceSets["androidTest"].assets.srcDir("$projectDir/schemas")
}

androidComponents.onVariants(androidComponents.selector().withBuildType("release")) { variant ->
    if (compactParcelOcr) variant.packaging.jniLibs.useLegacyPackaging.set(true)
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.navigation.compose)

    // Room Database
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    // DataStore
    implementation(libs.androidx.datastore.preferences)

    // Glance Widget
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)
    implementation(libs.androidx.work.runtime)

    // Coroutines & Serialization
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    // Parcel center: offline barcode scanning (bundled model, no GMS) + CameraX
    implementation(libs.mlkit.barcode.scanning)
    debugImplementation(libs.mlkit.text.chinese)
    releaseImplementation(if (compactParcelOcr) libs.mlkit.text.downloadable.chinese else libs.mlkit.text.chinese)
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.androidx.camera.mlkit.vision)

    testImplementation(libs.junit)
    testImplementation(libs.json)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.room.testing)
    debugImplementation(libs.androidx.ui.tooling)
}
