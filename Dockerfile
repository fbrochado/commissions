FROM node:26-alpine AS web
WORKDIR /web
# Node 26 no longer ships corepack, which picks the Yarn version from package.json.
RUN npm install --global corepack && corepack enable
COPY web/ ./
RUN mkdir -p dist && if grep -qs '"build"' package.json; then yarn install --immutable && yarn build; fi

FROM maven:3.9-eclipse-temurin-25-alpine AS build
WORKDIR /src
COPY pom.xml .
RUN --mount=type=cache,target=/root/.m2 mvn -q -B dependency:go-offline
COPY contracts contracts
COPY db db
COPY src src
COPY --from=web /web/dist src/main/resources/static
RUN --mount=type=cache,target=/root/.m2 mvn -q -B -Dmaven.test.skip=true package

FROM eclipse-temurin:25-jre-alpine
WORKDIR /app
COPY --from=build /src/target/app.jar .
RUN adduser -D app
USER app
EXPOSE 4200
CMD ["java", "-XX:MaxRAMPercentage=60", "-jar", "app.jar"]
