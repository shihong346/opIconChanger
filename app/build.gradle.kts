plugins { id("com.android.application") }

android {
    namespace = "io.github.colorosiconworkshop"
    compileSdk = 35
    defaultConfig { applicationId = "io.github.colorosiconworkshop"; minSdk = 26; targetSdk = 35; versionCode = 13; versionName = "1.3-beta" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    buildTypes { release { isMinifyEnabled = false } }
    packaging { resources { merges += "META-INF/xposed/*" } }
}
dependencies { compileOnly("io.github.libxposed:api:102.0.0") }
