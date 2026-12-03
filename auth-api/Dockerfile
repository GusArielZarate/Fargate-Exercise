FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src ./src
RUN mvn -q -B package -DskipTests

FROM eclipse-temurin:21-jre
WORKDIR /app
ENV PORT=8001 \
    DB_ENGINE=sqlite \
    SQLITE_PATH=/data/auth.db
COPY --from=build /src/target/auth-api.jar app.jar
RUN mkdir -p /data
EXPOSE 8001
CMD ["java", "-jar", "app.jar"]
