plugins {
    kotlin("jvm") version "2.3.21"
    kotlin("plugin.serialization") version "2.3.21"
    id("io.ktor.plugin") version "3.6.2"
    id("org.openapi.generator") version "7.28.0"
}

repositories { mavenCentral() }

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
    implementation("ch.qos.logback:logback-classic:1.5.18")
    testImplementation("io.ktor:ktor-server-test-host")
    testImplementation("io.ktor:ktor-client-mock")
    testImplementation(kotlin("test"))
}

tasks.test { useJUnitPlatform() }
