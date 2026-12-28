plugins { id("com.android.application") }

android {
    namespace = "io.eta.iconchanger"
    compileSdk = 34
    defaultConfig { applicationId = "io.github.colorosiconworkshop"; minSdk = 26; targetSdk = 35; versionCode = 14; versionName = "1.4-beta-theme-fix" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    buildTypes { release { isMinifyEnabled = false } }
    packaging { resources { merges += "META-INF/xposed/*" } }
}
dependencies {
    compileOnly("io.github.libxposed:api:102.0.0")
    compileOnly("androidx.annotation:annotation:1.9.1")
}
