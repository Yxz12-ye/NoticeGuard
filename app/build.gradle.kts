plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose)
    alias(libs.plugins.ksp)
}

android {
    namespace = "top.yexkr.noticeguard"
    compileSdk = 37
    defaultConfig {
        applicationId = "top.yexkr.noticeguard"
        minSdk = 29
        targetSdk = 37
        versionCode = 26121903
        versionName = "1.1.2"
        val repo = System.getenv("GITHUB_REPOSITORY") ?: "Yxz12-ye/NoticeGuard"
        buildConfigField("String", "RELEASES", "\"https://github.com/$repo/releases\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    sourceSets["androidTest"].assets.directories.add("schemas")
    testOptions.unitTests.isIncludeAndroidResources = true
    System.getenv("RELEASE_STORE_FILE")?.let { path ->
        val key = signingConfigs.create("production") {
            storeFile = file(path)
            storePassword = System.getenv("RELEASE_STORE_PASSWORD")
            keyAlias = System.getenv("RELEASE_KEY_ALIAS")
            keyPassword = System.getenv("RELEASE_KEY_PASSWORD")
        }
        buildTypes.getByName("release").signingConfig = key
    }
}
ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    implementation(libs.miuix.ui)
    implementation(libs.miuix.preference)
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.compose.foundation:foundation:1.12.0")
    implementation("androidx.compose.animation:animation:1.12.0")
    implementation("androidx.compose.material:material-icons-core:1.7.8")
    implementation("androidx.datastore:datastore-preferences:1.2.1")
    implementation("androidx.glance:glance-appwidget:1.1.1")
    implementation(libs.room.runtime)
    ksp(libs.room.compiler)
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.compose.ui:ui-test-junit4:1.12.0")
    androidTestImplementation(libs.room.testing)
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
}

tasks.withType<Test>().configureEach {
    systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
    listOf("host", "port").forEach { part ->
        System.getProperty("https.proxy${part.replaceFirstChar { it.uppercase() }}")?.let {
            systemProperty("robolectric.dependency.proxy.$part", it)
        }
    }
}
