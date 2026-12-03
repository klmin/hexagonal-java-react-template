plugins {
    java
    id("org.springframework.boot") version "4.2.0"
    id("io.spring.dependency-management") version "1.1.7"
    // 코드 포맷 검사. ./gradlew build 의 check 에 spotlessCheck 가 포함된다. 고치기: ./gradlew spotlessApply
    id("com.diffplug.spotless") version "8.12.0"
}

group = "com.example"
version = "0.0.1-SNAPSHOT"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

repositories {
    mavenCentral()
}

// jOOQ 코드 생성 전용 소스셋 (src/jooqCodegen). 앱에는 포함되지 않는다.
val jooqCodegen = sourceSets.create("jooqCodegen")

// OpenTelemetry Java 에이전트. 앱 jar에는 넣지 않고 -javaagent 로 붙인다 (bootRun, Docker 이미지)
val otelAgent: Configuration by configurations.creating {
    isTransitive = false
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-jooq")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:3.2.1")
    // 현재 트레이스 id 를 메트릭 exemplar 에 넣을 때 쓴다. 에이전트가 붙으면 에이전트의 트레이스로 연결되고, 없으면 아무 동작도 하지 않는다
    implementation("io.opentelemetry:opentelemetry-api")
    otelAgent("io.opentelemetry.javaagent:opentelemetry-javaagent:2.34.0")
    developmentOnly("org.springframework.boot:spring-boot-docker-compose")
    runtimeOnly("org.postgresql:postgresql")
    implementation("io.micrometer:micrometer-registry-prometheus")

    testImplementation("org.springframework.boot:spring-boot-starter-actuator-test")
    testImplementation("org.springframework.boot:spring-boot-starter-data-jpa-test")
    testImplementation("org.springframework.boot:spring-boot-starter-flyway-test")
    testImplementation("org.springframework.boot:spring-boot-starter-jooq-test")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("com.tngtech.archunit:archunit-junit5:1.5.1")
    testImplementation("io.opentelemetry:opentelemetry-sdk-testing")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")

    "jooqCodegenImplementation"("org.jooq:jooq-codegen")
    "jooqCodegenImplementation"("org.flywaydb:flyway-core")
    "jooqCodegenImplementation"("org.flywaydb:flyway-database-postgresql")
    "jooqCodegenImplementation"("org.testcontainers:testcontainers-postgresql")
    "jooqCodegenRuntimeOnly"("org.postgresql:postgresql")
    "jooqCodegenRuntimeOnly"("org.slf4j:slf4j-simple")
}

// Flyway 마이그레이션 -> 임시 PostgreSQL(Testcontainers) -> jOOQ 코드 생성
// 마이그레이션 파일이 바뀔 때만 다시 실행된다.
val migrationDir = layout.projectDirectory.dir("src/main/resources/db/migration")
val jooqOutputDir = layout.buildDirectory.dir("generated-sources/jooq")
val jooqPackage = "com.example.template.common.jooq"

val generateJooq = tasks.register<JavaExec>("generateJooq") {
    group = "build"
    description = "Flyway 마이그레이션으로 jOOQ 코드를 생성한다 (Docker 필요)"
    classpath = jooqCodegen.runtimeClasspath
    mainClass = "codegen.JooqCodegen"
    // 안내 메시지(한글)가 Windows 기본 인코딩(MS949)으로 나와 Gradle 출력에서 깨지지 않게
    jvmArgs("-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8")
    inputs.dir(migrationDir).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files(jooqCodegen.runtimeClasspath).withNormalizer(ClasspathNormalizer::class)
    // 패키지를 바꾸면(scripts/init-project.mjs) 다시 생성되게 입력으로 등록한다
    inputs.property("jooqPackage", jooqPackage)
    outputs.dir(jooqOutputDir)
    outputs.cacheIf { true }
    argumentProviders.add(
        CommandLineArgumentProvider {
            listOf(
                migrationDir.asFile.absolutePath,
                jooqOutputDir.get().asFile.absolutePath,
                jooqPackage,
            )
        },
    )
    // 이전 패키지로 생성된 코드가 남아 같이 컴파일되지 않게 비우고 생성한다
    doFirst {
        jooqOutputDir.get().asFile.deleteRecursively()
    }
}

sourceSets.main {
    java.srcDir(generateJooq.map { jooqOutputDir })
}

tasks.withType<Test> {
    useJUnitPlatform()
    testLogging {
        // Docker가 없어 skip된 테스트를 CI 로그에서 바로 보이게
        events("skipped", "failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
    addTestListener(object : TestListener {
        override fun beforeSuite(suite: TestDescriptor) {}
        override fun beforeTest(testDescriptor: TestDescriptor) {}
        override fun afterTest(testDescriptor: TestDescriptor, result: TestResult) {}
        override fun afterSuite(suite: TestDescriptor, result: TestResult) {
            if (suite.parent == null) {
                println(
                    "Tests: ${result.testCount}, passed: ${result.successfulTestCount}, " +
                        "failed: ${result.failedTestCount}, skipped: ${result.skippedTestCount}",
                )
            }
        }
    })
}

// openapi/openapi.json(API 계약)을 현재 코드 기준으로 다시 쓴다 (Docker 필요)
tasks.register<Test>("updateOpenApi") {
    group = "documentation"
    description = "openapi/openapi.json 을 현재 API로 갱신한다"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    filter.includeTestsMatching("*OpenApiSpecTests")
    systemProperty("openapi.update", "true")
    outputs.upToDateWhen { false }
    // Docker가 없으면 테스트가 skip되어 스펙을 갱신하지 못한 채 성공으로 끝나므로 실패시킨다
    var updated = false
    addTestListener(object : TestListener {
        override fun beforeSuite(suite: TestDescriptor) {}
        override fun beforeTest(testDescriptor: TestDescriptor) {}
        override fun afterTest(testDescriptor: TestDescriptor, result: TestResult) {}
        override fun afterSuite(suite: TestDescriptor, result: TestResult) {
            if (suite.parent == null) {
                updated = result.successfulTestCount > 0
            }
        }
    })
    doLast {
        if (!updated) {
            throw GradleException("openapi/openapi.json 을 갱신하지 못했습니다. Docker를 실행한 뒤 다시 실행하세요.")
        }
    }
}

// Docker 이미지에는 실행 jar(bootJar) 하나만 쓴다
tasks.jar {
    enabled = false
}

// 에이전트 jar를 build/otel 에 고정된 이름으로 둔다. Dockerfile과 bootRun이 이 경로를 쓴다
val otelAgentDir = layout.buildDirectory.dir("otel")
val copyOtelAgent = tasks.register<Copy>("copyOtelAgent") {
    from(otelAgent)
    into(otelAgentDir)
    rename { "opentelemetry-javaagent.jar" }
}

tasks.bootJar {
    dependsOn(copyOtelAgent)
}

// 로컬 실행도 운영과 같이 에이전트를 붙인다. 기본값은 otel-agent.properties, 환경변수(OTEL_*)가 우선한다
tasks.withType<org.springframework.boot.gradle.tasks.run.BootRun> {
    dependsOn(copyOtelAgent)
    // backend/.env 는 Spring만 읽고 에이전트는 읽지 않는다. 거기 적은 OTEL_* 값은 환경변수로 넘긴다 (OS 환경변수가 우선)
    val dotenv = layout.projectDirectory.file(".env").asFile
    if (dotenv.isFile) {
        dotenv
            .readLines()
            .map { it.trim() }
            .filter { it.startsWith("OTEL_") && "=" in it }
            .map { it.substringBefore("=").trim() to it.substringAfter("=").trim() }
            .filter { (key, _) -> System.getenv(key) == null }
            .forEach { (key, value) -> environment(key, value) }
    }
    val agentJar = otelAgentDir.map { it.file("opentelemetry-javaagent.jar").asFile.absolutePath }
    val agentConfig = layout.projectDirectory.file("otel-agent.properties").asFile.absolutePath
    jvmArgumentProviders.add(
        CommandLineArgumentProvider {
            listOf("-javaagent:${agentJar.get()}", "-Dotel.javaagent.configuration-file=$agentConfig")
        },
    )
}

// 자바: palantir-java-format (google-java-format 기반, 4칸 들여쓰기). jOOQ 생성 코드(build/)는 대상이 아니다
// Gradle 스크립트: ktlint, 규칙은 루트 .editorconfig
spotless {
    java {
        target("src/**/*.java")
        palantirJavaFormat("2.103.0")
        removeUnusedImports()
    }
    kotlinGradle {
        target("*.gradle.kts")
        ktlint("1.8.0").setEditorConfigPath(rootProject.file("../.editorconfig"))
    }
}
