extension {
    name = "extensions/locket-dio.mpe"
}

android {
    namespace = "org.shindouaris.extension"
    buildFeatures { buildConfig = true }
    defaultConfig {
        minSdk = 29
        buildConfigField("String", "BUNDLE_VERSION", "\"${rootProject.version}\"")
    }
    sourceSets.getByName("main") {
        val source = rootProject.file("locket/extensions/locket/src/main")
        manifest.srcFile(source.resolve("AndroidManifest.xml"))
        java.srcDir(source.resolve("java"))
    }
}

dependencies {
    compileOnly("com.google.android.gms:play-services-tasks:18.2.0") { isTransitive = false }
    compileOnly("org.jetbrains.kotlin:kotlin-stdlib:2.2.21")
}
