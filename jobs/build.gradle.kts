plugins {
    application
}

description = "Phase 2 job-ad model: MPSV open-data parser, mapper, idempotent loader and model validation report"

dependencies {
    api(project(":store"))
    api(project(":boards"))
    api(project(":crawler"))
    implementation("tools.jackson.core:jackson-databind:3.1.8")
    implementation("org.flywaydb:flyway-core:13.15.0")
    implementation("org.flywaydb:flyway-database-postgresql:13.15.0")
    implementation("org.postgresql:postgresql:42.7.15")
    runtimeOnly("ch.qos.logback:logback-classic:1.5.38")

    testImplementation("org.testcontainers:testcontainers-postgresql:2.0.5")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter:2.0.5")
}

application {
    mainClass = "cz.jobsearcher.jobs.ModelValidationMain"
}

tasks.named<JavaExec>("run") {
    workingDir = rootProject.projectDir
    jvmArgs("-Xmx2g")
}
