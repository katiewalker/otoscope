import java.net.URI
import java.security.MessageDigest

plugins {
    kotlin("jvm") version "2.3.21"
    kotlin("plugin.serialization") version "2.3.21"
    id("io.ktor.plugin") version "3.6.2"
    id("org.openapi.generator") version "7.28.0"
    id("com.apollographql.apollo") version "4.4.4"
}

kotlin { jvmToolchain(21) }

application { mainClass.set("otoscope.MainKt") }

// API models generated from the OpenAPI spec on each build.
val apiModels = layout.buildDirectory.dir("generated/openapi")

openApiGenerate {
    generatorName.set("kotlin-server")
    library.set("ktor")
    inputSpec.set(rootProject.file("api/otoscope.yaml").path)
    outputDir.set(apiModels.get().asFile.path)
    packageName.set("otoscope.api")
    modelPackage.set("otoscope.api.model")
    globalProperties.set(mapOf("models" to "", "modelDocs" to "false"))
    configOptions.set(mapOf("serializationLibrary" to "kotlinx_serialization", "enumPropertyNaming" to "UPPERCASE"))
}

sourceSets.main { kotlin.srcDir(apiModels.map { it.dir("src/main/kotlin") }) }
tasks.compileKotlin { dependsOn(tasks.openApiGenerate) }

// GitHub's GraphQL schema, from the @octokit/graphql-schema npm package, checked against its published SHA-1.
val githubSchemaVersion = "16.0.0"
val githubSchemaSha1 = "875150649a29e7609cd3ad5419c70b109225f596"
val githubSchemaDir = layout.buildDirectory.dir("github-schema")
val downloadGitHubSchema by tasks.registering {
    val out = githubSchemaDir.map { it.file("schema.graphqls") }
    outputs.file(out)
    inputs.property("version", githubSchemaVersion)
    doLast {
        val url = "https://registry.npmjs.org/@octokit/graphql-schema/-/graphql-schema-$githubSchemaVersion.tgz"
        val bytes = URI(url).toURL().readBytes()
        val sha1 = MessageDigest.getInstance("SHA-1").digest(bytes).joinToString("") { "%02x".format(it) }
        check(sha1 == githubSchemaSha1) { "SHA-1 of $url is $sha1, expected $githubSchemaSha1" }
        val tgz = temporaryDir.resolve("schema.tgz").apply { writeBytes(bytes) }
        val schema = tarTree(resources.gzip(tgz)).matching { include("package/schema.graphql") }.singleFile
        schema.copyTo(out.get().asFile, overwrite = true)
    }
}

apollo {
    service("github") {
        packageName.set("otoscope.github.graphql")
        srcDir("src/main/graphql/otoscope")
        schemaFiles.from(downloadGitHubSchema)
        mapScalar("DateTime", "kotlin.String")
        mapScalar("URI", "kotlin.String")
        mapScalar("HTML", "kotlin.String")
        mapScalar("GitObjectID", "kotlin.String")
    }
}

dependencies {
    implementation("io.ktor:ktor-server-core")
    implementation("io.ktor:ktor-server-netty")
    implementation("io.ktor:ktor-server-content-negotiation")
    implementation("io.ktor:ktor-server-sessions")
    implementation("io.ktor:ktor-server-status-pages")
    implementation("io.ktor:ktor-server-call-logging")
    implementation("io.ktor:ktor-serialization-kotlinx-json")
    implementation("io.ktor:ktor-client-core")
    implementation("io.ktor:ktor-client-cio")
    implementation("io.ktor:ktor-client-content-negotiation")
    implementation("com.apollographql.apollo:apollo-runtime:4.4.4")
    // Lets Apollo send its requests through our Ktor HttpClient, so the fake HttpClient in
    // AppTest answers GraphQL queries as well as the sign-in calls.
    implementation("com.apollographql.ktor:apollo-engine-ktor:0.1.1")
    implementation("com.google.crypto.tink:tink:1.24.0")
    implementation("ch.qos.logback:logback-classic:1.5.18")
    testImplementation("io.ktor:ktor-server-test-host")
    testImplementation("io.ktor:ktor-client-mock")
    testImplementation(kotlin("test"))
}

tasks.test { useJUnitPlatform() }
