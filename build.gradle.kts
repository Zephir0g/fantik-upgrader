plugins {
	java
	id("org.springframework.boot") version "4.1.2"
	id("io.spring.dependency-management") version "1.1.7"
}

group = "dev.fantik"
version = "0.1.0"
description = "FANTIK - mock CS2 skin upgrader game (play money only)"

java {
	toolchain {
		languageVersion = JavaLanguageVersion.of(17)
	}
}

repositories {
	mavenCentral()
}

dependencies {
	implementation("org.springframework.boot:spring-boot-h2console")
	implementation("org.springframework.boot:spring-boot-starter-data-jpa")
	implementation("org.springframework.boot:spring-boot-starter-thymeleaf")
	implementation("org.springframework.boot:spring-boot-starter-validation")
	implementation("org.springframework.boot:spring-boot-starter-webmvc")
	// Skinport отдаёт прайс-лист только в Brotli, в JDK декодера нет
	implementation("org.brotli:dec:0.1.2")
	// Только хэширование паролей (BCrypt), без фильтров Spring Security
	implementation("org.springframework.security:spring-security-crypto")
	runtimeOnly("com.h2database:h2")
	// Внешняя база на хостинге (переменная DATABASE_URL), локально по-прежнему H2
	runtimeOnly("org.postgresql:postgresql")
	annotationProcessor("org.springframework.boot:spring-boot-configuration-processor")
	testImplementation("org.springframework.boot:spring-boot-starter-data-jpa-test")
	testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
	// Настоящий PostgreSQL в тестах, без Docker: схема и запросы проверяются на той же СУБД, что и на хостинге
	testImplementation("io.zonky.test:embedded-postgres:2.2.2")
	testImplementation(platform("io.zonky.test.postgres:embedded-postgres-binaries-bom:17.12.0"))
	testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<Test> {
	useJUnitPlatform()
}

// Нужен только исполняемый jar: "plain"-вариант без зависимостей сбивал бы Dockerfile,
// который копирует build/libs/*.jar
tasks.jar {
	enabled = false
}

// При `gradlew bootRun` шаблоны, CSS и JS читаются прямо из src/main/resources:
// поправил файл — обновил страницу, пересборка не нужна
tasks.bootRun {
	sourceResources(sourceSets["main"])
}
