import com.github.gradle.node.npm.task.NpmTask

plugins {
    kotlin("jvm") version "2.2.10"
    kotlin("plugin.spring") version "2.2.10"
    id("org.springframework.boot") version "3.5.7"
    id("io.spring.dependency-management") version "1.1.7"
    id("com.diffplug.spotless") version "8.0.0"
    id("org.openapi.generator") version "7.16.0"
    id("org.jooq.jooq-codegen-gradle") version "3.20.8"
    id("com.github.ben-manes.versions") version "0.53.0"
    id("com.github.node-gradle.node") version "7.1.0"
    // TODO: remove
    kotlin("plugin.serialization") version "2.2.0"
}

group = "er.codes"
version = "0.0.1-SNAPSHOT"
description = "salty-vote"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

repositories {
    mavenCentral()
}

val jooqVer = "3.20.8"
val springdocVer = "2.8.12"
val kotlinLoggingVer = "7.0.13"

// 1.21.3 (Spring Boot's default) speaks a Docker API version that Docker Engine 29 rejects
extra["testcontainers.version"] = "1.21.4"
dependencies {
    implementation("org.springframework.boot:spring-boot-starter")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-jooq")
    implementation("org.springframework.boot:spring-boot-starter-mail")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-websocket")
    implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:$springdocVer")

    implementation("com.fasterxml.jackson.module:jackson-module-kotlin")
    implementation("com.fasterxml.jackson.datatype:jackson-datatype-jsr310")
    implementation("io.micrometer:micrometer-tracing-bridge-brave")
    implementation("org.flywaydb:flyway-core")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("org.jetbrains.kotlin:kotlin-reflect")
    implementation("io.github.oshai:kotlin-logging-jvm:$kotlinLoggingVer")

    // jooq
    implementation("org.jooq:jooq:$jooqVer")
    implementation("org.jooq:jooq-kotlin:$jooqVer")
    implementation("org.jooq:jooq-kotlin-coroutines:$jooqVer")
    implementation("org.jooq:jooq-postgres-extensions:$jooqVer")
    jooqCodegen("org.jooq:jooq-postgres-extensions:$jooqVer")
    jooqCodegen("org.postgresql:postgresql")

    // scraping
    implementation("org.seleniumhq.selenium:selenium-java:4.38.0")
    implementation("org.jsoup:jsoup:1.21.2")
    implementation("it.skrape:skrapeit:1.2.2")
    // TODO: remove
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")

    developmentOnly("org.springframework.boot:spring-boot-devtools")

    runtimeOnly("io.micrometer:micrometer-registry-prometheus")
    runtimeOnly("org.postgresql:postgresql")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit5")
    testImplementation("org.springframework.security:spring-security-test")
    testImplementation("org.testcontainers:junit-jupiter")
    testImplementation("org.testcontainers:postgresql")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

spotless {
    kotlin {
        target("**/*.kt")
        targetExclude("**/jooq/**") // jooq generated code
        ktlint()
    }
    kotlinGradle {
        target("*.gradle.kts")
        ktlint()
    }
    typescript {
        target("frontend/src/**/*.ts")
        targetExclude("**/generated/**", "node_modules/**")
        prettier()
    }
    css {
        target("frontend/*.css")
        targetExclude("frontend/build/**", "frontend/node_modules/**", "src/main/resources/static/**")
        prettier()
    }
    yaml {
        target("**/*.yml", "**/*.yaml")
        targetExclude("frontend/build/**", "frontend/node_modules/**")
        prettier()
    }
}

kotlin {
    compilerOptions {
        freeCompilerArgs.addAll("-Xjsr305=strict")
    }
}

node {
    version.set("22.16.0")
    npmVersion.set("10.9.2")
    download.set(true)
    nodeProjectDir.set(file("${project.projectDir}/frontend"))
}

val skipFrontend = project.hasProperty("skipFrontend")

tasks.register<NpmTask>("buildFrontend") {
    dependsOn("npmInstall")
    npmCommand.set(listOf("run", "build"))
    inputs.dir("frontend/src")
    outputs.dir("frontend/build")
    onlyIf { !skipFrontend }
}

tasks.register<Copy>("copyFrontend") {
    dependsOn("buildFrontend")
    from("frontend/build")
    into("${layout.buildDirectory.get()}/resources/main/static")
    onlyIf { !skipFrontend }
}

tasks.named("processResources") {
    if (!skipFrontend) {
        dependsOn("copyFrontend")
    }
}

tasks.named<Delete>("clean") {
    delete("frontend/build")
    delete("src/main/resources/static")
}

tasks.withType<Test> {
    useJUnitPlatform()
    // Tests never call live websites: everything but localhost ends at a proxy that does not exist
    listOf("http", "https").forEach {
        systemProperty("$it.proxyHost", "127.0.0.1")
        systemProperty("$it.proxyPort", "9")
    }
}

jooq {
    configuration {
        jdbc {
            driver = "org.postgresql.Driver"
            url = "jdbc:postgresql://localhost:5434/saltyvote_db"
            user = "saltyvote"
            password = "totally-secure-password"
        }
        generator {
            name = "org.jooq.codegen.KotlinGenerator"
            database {
                name = "org.jooq.meta.postgres.PostgresDatabase"
                inputSchema = "public"
                // ignore stuff from flyway and citext extension
                excludes = """
                    flyway_schema_history |
                    regex.* |
                    regexp.* |
                    citext.* |
                    textic.*"""
            }
            target {
                packageName = "er.codes.saltyvote.jooq"
                directory = "$projectDir/src/main/kotlin/"
            }
            generate {
                daos = true
                springDao = true
            }
        }
    }
}

openApiGenerate {
    generatorName.set("typescript-fetch")
    inputSpec.set("$rootDir/src/main/resources/openapi-doc.json") // path to your OpenAPI spec
    outputDir.set("$rootDir/frontend/src/generated") // output directory
}
