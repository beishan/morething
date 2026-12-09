FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
COPY src src
RUN mvn -B package

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /app/target/morething-backend-0.1.0-SNAPSHOT.jar app.jar
RUN mkdir -p /app/data && chown 10001:10001 /app/data
USER 10001:10001
ENTRYPOINT ["java", "-jar", "app.jar"]
