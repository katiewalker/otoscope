plugins {
    kotlin("jvm") version "2.3.21"
    id("io.ktor.plugin") version "3.6.2"
}

repositories { mavenCentral() }

kotlin { jvmToolchain(21) }

application { mainClass.set("otoscope.MainKt") }

dependencies {
    implementation("io.ktor:ktor-server-core")
    implementation("io.ktor:ktor-server-netty")
    implementation("io.ktor:ktor-server-call-logging")
    implementation("ch.qos.logback:logback-classic:1.5.18")
    testImplementation("io.ktor:ktor-server-test-host")
    testImplementation(kotlin("test"))
}

tasks.test { useJUnitPlatform() }
