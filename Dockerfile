# Image of the job searcher app (web service). Built by .github/workflows/image.yml.

# --- build: the Gradle image (no wrapper download inside Docker) -------------------------------
FROM gradle:9.8.0-jdk25-alpine AS build
ENV GRADLE_USER_HOME=/home/gradle/.gradle
WORKDIR /workspace
COPY settings.gradle.kts build.gradle.kts gradle.properties ./
# What :app:bootJar needs: app -> store -> companies, and app -> jobs -> crawler, boards. The other modules of settings.gradle.kts
# only need to exist as (empty) directories, because Gradle 9 fails on a missing project dir.
COPY app/build.gradle.kts app/
COPY app/src/main app/src/main
COPY store/build.gradle.kts store/
COPY store/src/main store/src/main
COPY companies/build.gradle.kts companies/
COPY companies/src/main companies/src/main
COPY jobs/build.gradle.kts jobs/
COPY jobs/src/main jobs/src/main
COPY crawler/build.gradle.kts crawler/
COPY crawler/src/main crawler/src/main
COPY boards/build.gradle.kts boards/
COPY boards/src/main boards/src/main
RUN mkdir -p websites sources poc
RUN --mount=type=cache,id=job-searcher-gradle,target=/home/gradle/.gradle \
    gradle :app:bootJar -x test --no-daemon --console=plain

# --- runtime ----------------------------------------------------------------------------------
FROM eclipse-temurin:25-jre
RUN groupadd --system --gid 10001 jobsearcher \
 && useradd --system --uid 10001 --gid jobsearcher --home-dir /app --shell /usr/sbin/nologin jobsearcher
WORKDIR /app
COPY --from=build /workspace/app/build/libs/job-searcher.jar /app/job-searcher.jar
USER jobsearcher
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-XX:+ExitOnOutOfMemoryError", "-jar", "/app/job-searcher.jar"]
