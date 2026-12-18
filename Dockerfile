# syntax=docker/dockerfile:1
# Build with the Gradle wrapper, extract Spring Boot's layers (dependencies change less often than
# code, so image layers cache well), and run on a distroless JRE as a non-root user.
FROM eclipse-temurin:21-jdk@sha256:a23dfdaf46f0fed2a5332565fe504fc02cfe0149ca68f6a58722ab96020cf68d AS build
WORKDIR /src
COPY gradlew settings.gradle.kts build.gradle.kts gradle.properties ./
COPY gradle gradle
# The lockfile, when there is one (gradle/ carries verification-metadata.xml): every resolved
# version is the locked one, and every artifact matches its recorded checksum.
COPY gradle.lockfil[e] ./
RUN ./gradlew --no-daemon dependencies > /dev/null
COPY src src
COPY api api
COPY contracts contracts
COPY access.yaml access.yaml
RUN ./gradlew --no-daemon bootJar -x test \
 && java -Djarmode=tools -jar build/libs/app.jar extract --layers --destination /extracted

FROM gcr.io/distroless/java21-debian13:nonroot@sha256:249e69f52732caa6fe4d316fbad209a624ca9652f9c3f61a0dfc91105bdee0e3
# /app belongs to the non-root user, so the training run below can write its class archive there.
COPY --chown=nonroot:nonroot --from=build /extracted/dependencies/ /app/
COPY --chown=nonroot:nonroot --from=build /extracted/spring-boot-loader/ /app/
COPY --chown=nonroot:nonroot --from=build /extracted/snapshot-dependencies/ /app/
COPY --chown=nonroot:nonroot --from=build /extracted/application/ /app/
WORKDIR /app
# Distroless's nonroot user, by number: Kubernetes can only verify runAsNonRoot for a numeric user.
USER 65532:65532
# Class data sharing: start the application once, up to its refresh (no network, no listening),
# and keep the classes it loaded in an archive. Starting from the archive is markedly faster, which
# matters when OpenChoreo adds replicas under load. Security off for the training run only.
RUN ["java", "-XX:ArchiveClassesAtExit=app.jsa", "-Dspring.context.exit=onRefresh", "-Dapp.security.enabled=false", "-jar", "app.jar"]
EXPOSE 8080
ENTRYPOINT ["java", "-XX:SharedArchiveFile=app.jsa", "-XX:MaxRAMPercentage=75", "-XX:+ExitOnOutOfMemoryError", "-jar", "app.jar"]
