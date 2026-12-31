plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.pcremote"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.pcremote"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    flavorDimensions += "device"
    productFlavors {
        create("mobile") { dimension = "device" }
        create("wear") {
            dimension = "device"
            minSdk = 30
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    // The desktop's local CA (ca.pem, made by scripts/gen_certs.sh) is bundled as res/raw/pc_remote_ca.
    // The app trusts only this CA when talking to the desktop.
    sourceSets["main"].res.srcDir(layout.buildDirectory.dir("generated/ca-res"))
}

val copyCa by tasks.registering(Sync::class) {
    val caPath = System.getenv("PC_REMOTE_CA_FILE")
        ?: "${System.getProperty("user.home")}/.local/share/pc-remote/ca.pem"
    from(file(caPath)) { rename { "pc_remote_ca.pem" } }
    into(layout.buildDirectory.dir("generated/ca-res/raw"))
}
tasks.named("preBuild") { dependsOn(copyCa) }

dependencies {
    implementation(project(":core"))
    implementation("com.github.mwiede:jsch:2.28.10")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")  // the real one; android.jar only has stubs
}
