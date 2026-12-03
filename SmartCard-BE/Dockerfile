FROM maven:3.9-eclipse-temurin-25-alpine AS build
WORKDIR /build
COPY pom.xml .
COPY src ./src
RUN --mount=type=cache,target=/root/.m2,sharing=locked \
    for attempt in 1 2 3; do \
        mvn -B -U -DskipTests package && exit 0; \
        if [ "$attempt" -eq 3 ]; then exit 1; fi; \
        echo "Maven build failed on attempt $attempt; retrying in 5 seconds."; \
        sleep 5; \
    done

FROM eclipse-temurin:25-jre
WORKDIR /app
COPY --from=build /build/target/idp-backend-0.1.0.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
