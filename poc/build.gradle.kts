plugins {
    application
}

description = "Step 1 proof of concept: company list + website matching + validation"

dependencies {
    implementation(project(":crawler"))
    implementation(project(":companies"))
    implementation(project(":websites"))
    implementation(project(":sources"))
    implementation("tools.jackson.core:jackson-databind:3.1.8")
    runtimeOnly("ch.qos.logback:logback-classic:1.5.38")
}

application {
    mainClass = "cz.jobsearcher.poc.PocMain"
}

tasks.named<JavaExec>("run") {
    workingDir = rootProject.projectDir
}
