FROM maven:3.9-eclipse-temurin-25-alpine AS build
WORKDIR /src
COPY pom.xml .
RUN --mount=type=cache,target=/root/.m2 mvn -q -B dependency:go-offline
COPY . .
RUN --mount=type=cache,target=/root/.m2 mvn -q -B -DskipTests package

FROM eclipse-temurin:25-jre-alpine
WORKDIR /app
COPY --from=build /src/target/app.jar .
RUN adduser -D app
USER app
EXPOSE 4200
CMD ["java", "-XX:MaxRAMPercentage=60", "-jar", "app.jar"]
