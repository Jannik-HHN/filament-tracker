plugins { kotlin("jvm") }

kotlin { jvmToolchain(21) }

dependencies {
    implementation(project(":shared"))
    implementation("com.amazonaws:aws-lambda-java-core:1.2.3")
    implementation(platform("software.amazon.awssdk:bom:2.31.68"))
    implementation("software.amazon.awssdk:dynamodb")
    implementation("software.amazon.awssdk:ssm")
    implementation("software.amazon.awssdk:url-connection-client")
    implementation("com.squareup.okhttp3:okhttp-brotli:4.12.0")
    implementation("com.nimbusds:nimbus-jose-jwt:10.5")
    implementation("com.google.auth:google-auth-library-oauth2-http:1.40.0")
    testImplementation("junit:junit:4.13.2")
}

configurations.all {
    exclude(group = "software.amazon.awssdk", module = "netty-nio-client")
    exclude(group = "software.amazon.awssdk", module = "apache-client")
}

tasks.register<Zip>("lambdaZip") {
    archiveFileName.set("respool.zip")
    into("lib") {
        from(tasks.jar)
        from(configurations.runtimeClasspath)
    }
}

tasks.test {
    inputs.property("dynamoLocal", System.getenv("DYNAMODB_LOCAL") ?: "0")
}
