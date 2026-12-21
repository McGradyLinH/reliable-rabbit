# syntax=docker/dockerfile:1
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /workspace
COPY pom.xml ./
RUN --mount=type=cache,target=/root/.m2/repository mvn -B -ntp dependency:go-offline
COPY src/ src/
RUN --mount=type=cache,target=/root/.m2/repository mvn -B -ntp clean verify

FROM eclipse-temurin:21-jre-jammy AS runtime
WORKDIR /app
RUN mkdir data && chown 10001:10001 data
COPY --from=build /workspace/target/reliable-rabbit-*.jar app.jar
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]