plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.pcremote.core"
    compileSdk = 34

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    // The server's local CA (ca.pem, made by scripts/gen_certs.sh) is bundled as res/raw/pc_remote_ca.
    // The apps trust only this CA when talking to the server.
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
    implementation("com.github.mwiede:jsch:2.28.10")
    api("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    api("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")  // the real one; android.jar only has stubs
}
