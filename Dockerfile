# ServiceFlow collector. Build from the repository root:  docker build -t serviceflow .
FROM eclipse-temurin:17-jdk AS build
WORKDIR /src
COPY . .
RUN ./gradlew --no-daemon bootJar -x test

FROM eclipse-temurin:17-jre
RUN useradd --system --uid 10001 serviceflow
COPY --from=build /src/build/libs/serviceflow.jar /app/serviceflow.jar
USER 10001
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/serviceflow.jar"]
