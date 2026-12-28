plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "app.myown.contacts"
    compileSdk = 36
    defaultConfig {
        applicationId = "app.myown.contacts"
        minSdk = 26
        targetSdk = 36
        versionCode = 200
        versionName = "0.2.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    signingConfigs {
        // Clé de publication, fournie par l'environnement (workflow de release). Jamais dans le dépôt.
        System.getenv("MYOWN_KEYSTORE")?.let { path ->
            create("release") {
                storeFile = file(path)
                storePassword = System.getenv("MYOWN_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("MYOWN_KEY_ALIAS")
                keyPassword = System.getenv("MYOWN_KEY_PASSWORD")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Clé de publication si elle est fournie ; sinon clé de débogage, pour installer une
            // build locale. -Pmyown.unsigned produit un APK non signé (F-Droid signe lui-même).
            signingConfig = signingConfigs.findByName("release")
                ?: signingConfigs.getByName("debug").takeUnless { project.hasProperty("myown.unsigned") }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; buildConfig = true }
    testOptions { unitTests.isIncludeAndroidResources = true }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}
androidComponents { beforeVariants(selector().withBuildType("release")) { it.enableUnitTest = false } }

// L'Android simulé des tests passe par Gradle (nouvel essai et cache) : Robolectric le téléchargerait
// lui-même pendant les tests, et la moindre coupure les ferait échouer.
// Deux versions : celle des tests (sdk = 28) et celle dont Robolectric se sert pour lire les ressources.
val robolectricVersions = listOf("9-robolectric-4913185-2-i7", "15-robolectric-12650502-i7")
val robolectricJars by tasks.registering(Sync::class) {
    robolectricVersions.forEach { v ->
        from(configurations.detachedConfiguration(dependencies.create("org.robolectric:android-all-instrumented:$v")).apply { isTransitive = false })
    }
    into(layout.buildDirectory.dir("robolectric"))
}
tasks.withType<Test>().configureEach {
    dependsOn(robolectricJars)
    // Changer de serveur d'essai (RealServerTest) relance les tests.
    inputs.property("carddav", System.getenv("MYOWN_CARDDAV_URL") ?: "")
    systemProperty("robolectric.offline", "true")
    systemProperty("robolectric.dependency.dir", layout.buildDirectory.dir("robolectric").get().asFile.path)
}
kotlin { jvmToolchain(17) }

dependencies {
    implementation("app.myown.core:android:0.1.0")
    implementation(libs.androidx.navigation.compose)
    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    // Android simulé sur la machine de build : réglages, notifications, images et écrans, sans téléphone.
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation(platform(libs.compose.bom))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    // Vrai carnet d'adresses d'Android, dans un émulateur (lancé par la CI).
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:rules:1.6.1")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
