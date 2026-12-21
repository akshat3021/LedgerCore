FROM maven:3.9.11-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
COPY src src
RUN mvn -B -ntp -DskipTests package

FROM eclipse-temurin:21-jre-jammy
RUN apt-get update && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /opt/ledgercore
COPY --from=build /build/target/ledgercore-*.jar app.jar
COPY docs/sql/runtime-grants.sql runtime-grants.sql
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java","-Xmx256m","-jar","/opt/ledgercore/app.jar"]
