# Web app
FROM node:22-slim AS web
WORKDIR /src
COPY api ./api
COPY web/package.json web/package-lock.json ./web/
RUN cd web && npm ci
COPY web ./web
RUN cd web && npm run build

# Backend
FROM eclipse-temurin:21-jdk AS backend
WORKDIR /src
COPY gradlew settings.gradle.kts gradle.properties ./
COPY gradle ./gradle
RUN ./gradlew --version
COPY api ./api
COPY backend ./backend
RUN ./gradlew --no-daemon :backend:installDist -x test

# Runtime: the backend serves sign-in, webhooks, the API and the web app's files.
FROM eclipse-temurin:21-jre
COPY --from=backend /src/backend/build/install/backend /app
COPY --from=web /src/web/dist /app/web
ENV WEB_DIR=/app/web DATA_DIR=/data PORT=8080
EXPOSE 8080
CMD ["/app/bin/backend"]
