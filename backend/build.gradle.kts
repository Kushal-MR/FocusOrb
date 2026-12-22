plugins {
	java
	id("org.springframework.boot") version "4.2.1"
	id("io.spring.dependency-management") version "1.1.7"
}

group = "com.kushal.focusorb"
version = "0.0.1-SNAPSHOT"

java {
	toolchain {
		languageVersion = JavaLanguageVersion.of(25)
	}
}

repositories {
	mavenCentral()
}

// Security patches newer than the ones Spring Boot 4.2.1 picks. Delete these two lines
// once a Spring Boot release manages these versions (or newer) itself.
extra["jackson-bom.version"] = "3.1.10"
extra["logback.version"] = "1.6.10"

dependencies {
	implementation("org.springframework.boot:spring-boot-starter-actuator")
	implementation("org.springframework.boot:spring-boot-starter-flyway")
	implementation("org.springframework.boot:spring-boot-starter-jdbc")
	implementation("org.springframework.boot:spring-boot-starter-validation")
	implementation("org.springframework.boot:spring-boot-starter-webmvc")
	implementation("org.flywaydb:flyway-database-postgresql")
	developmentOnly("org.springframework.boot:spring-boot-docker-compose")
	runtimeOnly("org.postgresql:postgresql")
	testImplementation("org.springframework.boot:spring-boot-starter-actuator-test")
	testImplementation("org.springframework.boot:spring-boot-starter-flyway-test")
	testImplementation("org.springframework.boot:spring-boot-starter-jdbc-test")
	testImplementation("org.springframework.boot:spring-boot-starter-validation-test")
	testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
	testImplementation("org.springframework.boot:spring-boot-testcontainers")
	testImplementation("org.testcontainers:testcontainers-junit-jupiter")
	testImplementation("org.testcontainers:testcontainers-postgresql")
	testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

// Backends run in UTC. All columns are timestamptz, and local time is rebuilt from the
// stored zone offsets, so the machine's own timezone must never leak in. (It also broke
// the Postgres connection: this PC reports the legacy alias "Asia/Calcutta".)
val utc = "-Duser.timezone=UTC"

tasks.processResources {
	from(layout.projectDirectory.dir("../dashboard")) {
		into("static")
		exclude("README.md")
	}
}

tasks.withType<Test> {
	useJUnitPlatform()
	jvmArgs(utc)
}

sourceSets.test {
	resources.srcDir("../testdata")
}

tasks.named<org.springframework.boot.gradle.tasks.run.BootRun>("bootRun") {
	jvmArgs(utc)
}
