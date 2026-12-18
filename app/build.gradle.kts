plugins {
    id("org.springframework.boot") version "4.2.0"
    id("io.spring.dependency-management") version "1.1.7"
}

description = "Job searcher web service: upload and download of the PoC data bundle (Step 2 backend later)"

dependencies {
    implementation(project(":store"))
    implementation(project(":jobs"))
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-thymeleaf")
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    // Map libraries, served from the app itself (no CDN).
    implementation("org.webjars.npm:leaflet:1.9.4")
    implementation("org.webjars.npm:leaflet.markercluster:1.5.3")
    runtimeOnly("org.postgresql:postgresql")

    testImplementation(testFixtures(project(":store")))
    testImplementation("org.postgresql:postgresql")
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
    testImplementation("org.testcontainers:testcontainers-postgresql")
}

tasks.jar {
    enabled = false
}

tasks.bootJar {
    archiveFileName = "job-searcher.jar"
}
