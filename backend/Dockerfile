FROM maven:3.9-eclipse-temurin-25 AS build
WORKDIR /src
COPY pom.xml .
RUN mvn -B -q dependency:go-offline
COPY src ./src
RUN mvn -B -q -DskipTests package

FROM eclipse-temurin:25-jre-alpine
# pg_dump is used by the database backup feature
RUN apk add --no-cache postgresql16-client \
 && addgroup -S infralio && adduser -S infralio -G infralio \
 && mkdir -p /app/data && chown infralio:infralio /app/data
WORKDIR /app
COPY --from=build /src/target/infralio-platform-*.jar app.jar
ENV INFRALIO_STORAGE_PATH=/app/data/storage INFRALIO_BACKUP_DIR=/app/data/backups
VOLUME /app/data
USER infralio
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
