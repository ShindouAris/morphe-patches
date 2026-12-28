extension {
    name = "extensions/locket.mpe"
}

android {
    namespace = "me.toidicakhia.extension"
    buildFeatures { buildConfig = true }
    defaultConfig {
        minSdk = 29
        buildConfigField("String", "BUNDLE_VERSION", "\"${rootProject.version}\"")
    }
}

dependencies {
    compileOnly("com.google.android.gms:play-services-tasks:18.2.0") { isTransitive = false }
    compileOnly("org.jetbrains.kotlin:kotlin-stdlib:2.2.21")
}
