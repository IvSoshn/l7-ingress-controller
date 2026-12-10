# syntax=docker/dockerfile:1
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /workspace
COPY pom.xml .
COPY common/pom.xml common/
COPY ingress-service/pom.xml ingress-service/
COPY stub-service/pom.xml stub-service/
RUN --mount=type=cache,target=/root/.m2 mvn -q -B -pl stub-service -am -DskipTests dependency:go-offline
COPY stub-service/src stub-service/src
RUN --mount=type=cache,target=/root/.m2 mvn -q -B -pl stub-service -am -DskipTests package

FROM eclipse-temurin:21-jre-jammy
RUN useradd --uid 10001 --create-home --shell /usr/sbin/nologin app
WORKDIR /app
COPY --from=build /workspace/stub-service/target/stub-service-1.0.0.jar /app/app.jar
USER app
EXPOSE 8081
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-XX:+UseG1GC", "-jar", "/app/app.jar"]
