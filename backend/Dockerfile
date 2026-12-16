FROM maven:3.9.11-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml ./
COPY src/main ./src/main
RUN --mount=type=cache,target=/root/.m2/repository \
    --mount=type=secret,id=maven_settings,target=/root/.m2/settings.xml \
    --mount=type=secret,id=truststore,target=/opt/build-cacerts \
    if [ -f /opt/build-cacerts ]; then export MAVEN_OPTS=-Djavax.net.ssl.trustStore=/opt/build-cacerts; fi && \
    mvn -B -ntp -Dmaven.test.skip=true package

FROM eclipse-temurin:21-jre-jammy
WORKDIR /app
COPY --from=build /build/target/*.jar /app/hotel.jar
ENV SPRING_PROFILES_ACTIVE=prod
USER 10001:10001
EXPOSE 8090
ENTRYPOINT ["java","-XX:MaxRAMPercentage=75.0","-XX:+UseSerialGC","-XX:+ExitOnOutOfMemoryError","-jar","/app/hotel.jar"]
