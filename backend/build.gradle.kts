plugins {
    kotlin("jvm") version "2.3.21"
    kotlin("plugin.serialization") version "2.3.21"
    id("io.ktor.plugin") version "3.6.2"
    id("org.openapi.generator") version "7.28.0"
    id("com.apollographql.apollo") version "4.4.4"
    id("dev.detekt") version "2.0.0-alpha.8"
    id("com.ncorti.ktfmt.gradle") version "0.29.0"
}

kotlin { jvmToolchain(21) }

ktfmt { kotlinLangStyle() }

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
    configOptions.set(
        mapOf(
            "serializationLibrary" to "kotlinx_serialization",
            "enumPropertyNaming" to "UPPERCASE",
        ),
    )
}

sourceSets.main { kotlin.srcDir(apiModels.map { it.dir("src/main/kotlin") }) }

tasks.compileKotlin { dependsOn(tasks.openApiGenerate) }

// The spec is split across api/*.yaml, so regenerate when any of them changes, not just
// otoscope.yaml.
tasks.openApiGenerate { inputs.dir(rootProject.file("api")) }

apollo {
    service("github") {
        packageName.set("otoscope.github.graphql")
        mapScalar("DateTime", "kotlin.String")
        mapScalar("URI", "kotlin.String")
        mapScalar("HTML", "kotlin.String")
        mapScalar("GitObjectID", "kotlin.String")
        // Refresh GitHub's schema with:
        //   GITHUB_TOKEN=$(gh auth token) ./gradlew
        // :backend:downloadGithubApolloSchemaFromIntrospection
        introspection {
            endpointUrl.set("https://api.github.com/graphql")
            schemaFile.set(file("src/main/graphql/schema.graphqls"))
            headers.put("Authorization", "Bearer ${System.getenv("GITHUB_TOKEN").orEmpty()}")
        }
    }
}

dependencies {
    implementation("io.ktor:ktor-server-core")
    implementation("io.ktor:ktor-server-netty")
    implementation("io.ktor:ktor-server-content-negotiation")
    implementation("io.ktor:ktor-server-sessions")
    implementation("io.ktor:ktor-server-status-pages")
    implementation("io.ktor:ktor-server-call-logging")
    implementation("io.ktor:ktor-server-auth")
    implementation("io.ktor:ktor-server-sse")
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

detekt {
    buildUponDefaultConfig = true
    config.setFrom(rootProject.file("config/detekt/detekt.yml"))
}

// The tasks with type resolution check every source set dir, which includes the OpenAPI and Apollo
// output.
val buildOutput = layout.buildDirectory.get().asFile

tasks.withType<dev.detekt.gradle.Detekt>().configureEach {
    exclude { it.file.startsWith(buildOutput) }
}

tasks.withType<dev.detekt.gradle.DetektCreateBaselineTask>().configureEach {
    exclude { it.file.startsWith(buildOutput) }
}

// check runs the tasks with type resolution, which find more, in place of the plain detekt task.
tasks.named("detekt") { enabled = false }

tasks.check { dependsOn("detektMain", "detektTest") }
