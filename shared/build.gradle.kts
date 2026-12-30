plugins { kotlin("jvm") }

kotlin { jvmToolchain(17) }

dependencies {
    api("com.squareup.okhttp3:okhttp:4.12.0")
    api("com.google.code.gson:gson:2.12.1")
    testImplementation("junit:junit:4.13.2")
}
