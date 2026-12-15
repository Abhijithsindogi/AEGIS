FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY . .
RUN mvn -B package
FROM eclipse-temurin:21-jre
WORKDIR /srv
COPY --from=build /src/target/field-service-0.1.0.jar app.jar
USER 10001
ENTRYPOINT ["java","-jar","app.jar"]
