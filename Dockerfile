ARG BUILD_IMAGE=maven:3.9.11-eclipse-temurin-21
ARG RUNTIME_IMAGE=eclipse-temurin:21-jre
FROM ${BUILD_IMAGE} AS build
WORKDIR /src
COPY pom.xml .
COPY shared shared
COPY triage triage
COPY assistant assistant
ARG SERVICE
RUN mvn -B -ntp -pl "$SERVICE" -am package -Dmaven.test.skip=true && cp "$SERVICE"/target/*.jar /app.jar

FROM ${RUNTIME_IMAGE}
WORKDIR /app
COPY --from=build /app.jar app.jar
USER 10001
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
