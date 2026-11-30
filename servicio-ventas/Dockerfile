# Etapa 1: compilación con Maven + JDK 21
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src ./src
RUN mvn -q -B clean package -DskipTests

# Etapa 2: ejecución con JRE 21 liviano
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
COPY --from=build /build/target/servicio-ventas-1.0.0.jar app.jar
EXPOSE 8081
ENTRYPOINT ["java", "-jar", "app.jar"]
