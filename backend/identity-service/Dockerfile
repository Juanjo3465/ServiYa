FROM maven:3.9-eclipse-temurin-21 AS build

WORKDIR /app

COPY pom.xml .
COPY src ./src

# -Dspring.cloud.contract.verifier.skip=true evita generar *-stubs.jar en la imagen de runtime (I8A-01).
RUN mvn clean package -DskipTests -Dspring.cloud.contract.verifier.skip=true

FROM eclipse-temurin:21-jre

WORKDIR /app

COPY --from=build /app/target/identity-service-*.jar app.jar

EXPOSE 8083

ENTRYPOINT ["java","-jar","app.jar"]
