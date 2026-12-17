plugins {
    application
    `java-test-fixtures`
}

description = "Permanent Postgres store: schema (Flyway), idempotent exporter of the PoC data, data bundle (zip), verification, client CLI"

dependencies {
    api("org.slf4j:slf4j-api:2.0.20")
    api(project(":companies"))
    implementation("tools.jackson.core:jackson-databind:3.1.8")
    implementation("org.flywaydb:flyway-core:13.15.0")
    implementation("org.flywaydb:flyway-database-postgresql:13.15.0")
    implementation("org.postgresql:postgresql:42.7.15")
    runtimeOnly("ch.qos.logback:logback-classic:1.5.38")

    testImplementation("org.testcontainers:testcontainers-postgresql:2.0.5")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter:2.0.5")
}

application {
    mainClass = "cz.jobsearcher.store.ExportMain"
}

tasks.named<JavaExec>("run") {
    workingDir = rootProject.projectDir
}
