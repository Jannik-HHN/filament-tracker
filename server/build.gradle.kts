import groovy.json.JsonSlurper
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

plugins { kotlin("jvm") }

kotlin { jvmToolchain(21) }

dependencies {
    implementation(project(":shared"))
    implementation("com.amazonaws:aws-lambda-java-core:1.2.3")
    implementation(platform("software.amazon.awssdk:bom:2.31.68"))
    implementation("software.amazon.awssdk:dynamodb")
    implementation("software.amazon.awssdk:url-connection-client")
    implementation("com.google.code.gson:gson:2.12.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:okhttp-brotli:4.12.0")
    implementation("com.nimbusds:nimbus-jose-jwt:10.5")
    implementation("com.google.auth:google-auth-library-oauth2-http:1.40.0")
    testImplementation("junit:junit:4.13.2")
}

configurations.all {
    exclude(group = "software.amazon.awssdk", module = "netty-nio-client")
    exclude(group = "software.amazon.awssdk", module = "apache-client")
}

tasks.register("lambdaZip") {
    description = "Build both Lambda archives using infra/local/google-wif.json"
    val libraries = files(tasks.jar, configurations.runtimeClasspath)
    val wif = rootProject.file("infra/local/google-wif.json")
    val base = layout.buildDirectory.file("distributions/respool.zip")
    val dispatch = layout.buildDirectory.file("distributions/respool-dispatch.zip")
    inputs.files(libraries)
    inputs.file(wif)
    outputs.files(base, dispatch)

    doLast {
        val message = "Expected Google AWS WIF configuration in infra/local/google-wif.json"
        val config = runCatching { JsonSlurper().parse(wif) }.getOrNull() as? Map<*, *>
        require(config != null && config["type"] == "external_account" &&
            config["subject_token_type"] == "urn:ietf:params:aws:token-type:aws4_request" &&
            (config["credential_source"] as? Map<*, *>)?.get("environment_id") == "aws1" &&
            !(config["service_account_impersonation_url"] as? String).isNullOrBlank() &&
            "private_key" !in config) { message }

        fun writeArchive(target: File, includeWif: Boolean) {
            ZipOutputStream(target.outputStream().buffered()).use { zip ->
                fun add(file: File, path: String) {
                    zip.putNextEntry(ZipEntry(path).apply { time = 0L })
                    file.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
                libraries.files.sortedBy { it.name }.forEach { add(it, "lib/${it.name}") }
                if (includeWif) add(wif, wif.name)
            }
        }
        writeArchive(base.get().asFile, false)
        writeArchive(dispatch.get().asFile, true)
    }
}

tasks.test {
    inputs.property("dynamoLocal", System.getenv("DYNAMODB_LOCAL") ?: "0")
}
