# syntax=docker/dockerfile:1
FROM maven:3.9.16-eclipse-temurin-21 AS build
WORKDIR /build

COPY pom.xml .
COPY src/main ./src/main
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -ntp -Dmaven.test.skip=true package \
    && cp target/ledgerguard-payment-api-*.jar /build/ledgerguard.jar

FROM eclipse-temurin:21-jre-noble AS runtime
RUN groupadd --system --gid 10001 ledgerguard \
    && useradd --system --uid 10001 --gid 10001 --no-create-home ledgerguard

WORKDIR /opt/ledgerguard
COPY --from=build /build/ledgerguard.jar ./ledgerguard.jar
COPY docker/flyway/afterMigrate.sql ./flyway/afterMigrate.sql

USER 10001:10001
ENV SERVER_ADDRESS=0.0.0.0
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/opt/ledgerguard/ledgerguard.jar"]
