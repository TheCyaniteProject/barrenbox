plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "dev.barrenbox"
    compileSdk = 35
    defaultConfig { applicationId = "dev.barrenbox"; minSdk = 26; targetSdk = 35; versionCode = 11; versionName = "0.6.0" }
    sourceSets["main"].assets.srcDir("../../web")
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/brandingAssets"))
    sourceSets["main"].res.srcDir(layout.buildDirectory.dir("generated/brandingRes"))
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies { implementation("androidx.core:core:1.15.0"); implementation("androidx.webkit:webkit:1.14.0"); testImplementation("junit:junit:4.13.2") }

// Keep the user-provided root icon.png as the single source for launcher branding.
val prepareBranding by tasks.registering(Sync::class) {
    from(rootProject.file("../icon.png"))
    into(layout.buildDirectory.dir("generated/brandingRes/drawable-nodpi"))
    rename { "launcher_art.png" }
}
val prepareUiBranding by tasks.registering(Copy::class) {
    from(rootProject.file("../icon2.png"))
    from(rootProject.file("../BRIDGES.md"))
    into(layout.buildDirectory.dir("generated/brandingAssets"))
}
tasks.named("preBuild").configure { dependsOn(prepareBranding, prepareUiBranding) }
