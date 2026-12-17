// Polite HTTP client ported from property-tracker (cz.propertytracker.crawl.http).
// Generic on purpose: this module is the future shared crawler library, so nothing job-specific goes here.
description = "Polite HTTP client: robots.txt, per-host pacing, retries, block cooldown"

dependencies {
    api("org.slf4j:slf4j-api:2.0.20")
    implementation("org.apache.httpcomponents.client5:httpclient5:5.6.5")
    implementation("com.github.crawler-commons:crawler-commons:1.6")

    testImplementation("org.wiremock:wiremock-standalone:3.13.2")
}
