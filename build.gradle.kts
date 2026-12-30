import groovy.json.JsonSlurper

plugins {

    val kotlinVersion = "2.1.21"

    kotlin("jvm") version kotlinVersion
    kotlin("plugin.spring") version kotlinVersion
    id("org.springframework.boot") version "3.3.2"
    id("io.spring.dependency-management") version "1.1.6"
    kotlin("plugin.jpa") version kotlinVersion
    kotlin("plugin.allopen") version kotlinVersion
//    kotlin("kapt") version kotlinVersion
    id("com.google.devtools.ksp") version "2.1.21-2.0.1"
    idea
}


noArg {
    annotation("jakarta.persistence.Enetity")
    annotation("javax.persistence.MappedSuperclass")
    annotation("javax.persistence.Embeddable")
}


group = "com.example"
version = "1.1.0"

tasks.bootJar {
    archiveFileName.set("app.jar")
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(17)
    }
}

repositories {
    mavenCentral()
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-aop")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-webflux")
    implementation("io.modelcontextprotocol.sdk:mcp-core:2.2.0")
    implementation("io.modelcontextprotocol.sdk:mcp-json-jackson2:2.2.0")
    implementation("com.google.zxing:core:3.5.4")
    implementation("com.apple.itunes.storekit:app-store-server-library:6.0.0")
    implementation("com.google.apis:google-api-services-androidpublisher:v3-rev20261215-2.9.4")
    implementation("com.google.auth:google-auth-library-oauth2-http:1.61.0")

    implementation("com.fasterxml.jackson.module:jackson-module-kotlin")
    implementation("org.jetbrains.kotlin:kotlin-reflect")
    implementation("io.github.oshai:kotlin-logging-jvm:5.1.4")

    implementation("io.jsonwebtoken:jjwt-api:0.12.6")
    implementation("io.jsonwebtoken:jjwt-impl:0.12.6")
    implementation("io.jsonwebtoken:jjwt-jackson:0.12.6")

    implementation("org.flywaydb:flyway-core")
    implementation("org.flywaydb:flyway-mysql")

    runtimeOnly("org.mariadb.jdbc:mariadb-java-client")

    implementation("io.github.openfeign.querydsl:querydsl-jpa:7.0")
    ksp("io.github.openfeign.querydsl:querydsl-ksp-codegen:7.0")
    annotationProcessor("io.github.openfeign.querydsl:querydsl-apt:7.0:jakarta")
//    implementation("com.querydsl:querydsl-jpa:5.1.0:jakarta")
//    implementation("com.querydsl:querydsl-apt:5.1.0:jakarta")
//    kapt("com.querydsl:querydsl-apt:5.1.0:jakarta")

    implementation("jakarta.persistence:jakarta.persistence-api")
    implementation("jakarta.annotation:jakarta.annotation-api")

    implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:2.0.2")
//    implementation("io.springfox:springfox-boot-starter:3.0.0")

    // AWS S3
    implementation(platform("software.amazon.awssdk:bom:2.25.0"))
    implementation("software.amazon.awssdk:s3")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit5")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

kotlin {
    compilerOptions {
        freeCompilerArgs.addAll("-Xjsr305=strict")
    }
}

tasks.withType<Test> {
    useJUnitPlatform()
}

idea {
    module {
        val kaptMain = file("build/generated/source/kapt/main")
        sourceDirs.add(kaptMain)
        generatedSourceDirs.add(kaptMain)
    }
}

// The developer workstation can contain the production signing resources.
if (providers.gradleProperty("developJar").isPresent) {
    tasks.processResources { exclude("credentials/**", "**/*.p8", "**/.env*") }
}
