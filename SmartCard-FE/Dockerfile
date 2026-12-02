FROM node:22-bookworm AS web-build
WORKDIR /build
COPY package.json package-lock.json ./
RUN npm ci
COPY index.html vite.config.js ./
COPY src ./src
RUN npm run build

FROM maven:3.9-eclipse-temurin-25 AS java-build
WORKDIR /build
COPY pom.xml .
COPY src ./src
RUN mvn -B -DskipTests package

FROM eclipse-temurin:25-jre
WORKDIR /app
COPY --from=web-build /build/dist ./dist
COPY --from=java-build /build/target/classes ./target/classes
COPY --from=java-build /build/target/dependency ./target/dependency
EXPOSE 8787
ENTRYPOINT ["java", "-Djava.awt.headless=true", "-cp", "target/classes:target/dependency/*", "vn.kma.desktop.WebApplication"]
