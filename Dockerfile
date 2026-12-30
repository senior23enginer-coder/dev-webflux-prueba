ARG BUILD_IMAGE=maven:3.9.11-eclipse-temurin-21
ARG RUNTIME_IMAGE=eclipse-temurin:21-jre
FROM ${BUILD_IMAGE} AS build
WORKDIR /src
COPY pom.xml .
COPY comun comun
COPY triage triage
COPY asistente asistente
ARG SERVICIO
RUN mvn -B -ntp -pl "$SERVICIO" -am package -Dmaven.test.skip=true && cp "$SERVICIO"/target/*.jar /app.jar

FROM ${RUNTIME_IMAGE}
WORKDIR /app
COPY --from=build /app.jar app.jar
USER 10001
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
