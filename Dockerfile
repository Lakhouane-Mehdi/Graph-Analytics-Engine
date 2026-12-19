# The jar and the frontend bundle are the same on every CPU, so both build stages run on the
# builder's own platform; only the runtime stage is per-platform (no emulated Maven or npm).

# ---------- Stage 1: Build backend ----------
FROM --platform=$BUILDPLATFORM eclipse-temurin:21-jdk AS build-backend

WORKDIR /build
COPY pom.xml mvnw mvnw.cmd ./
COPY .mvn .mvn
COPY src src

RUN chmod +x mvnw && ./mvnw package -DskipTests -B

# ---------- Stage 2: Build frontend ----------
FROM --platform=$BUILDPLATFORM node:22-alpine AS build-frontend

WORKDIR /build
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci
COPY frontend/ .
RUN npm run build

# ---------- Stage 3: Runtime ----------
FROM eclipse-temurin:21-jre AS runtime

WORKDIR /app

# Run as an unprivileged user. graph-data is created here, owned by that user, so a new
# named volume mounted on it starts with the right owner.
RUN groupadd --system app && useradd --system --gid app --no-create-home app \
    && mkdir -p /app/graph-data && chown app:app /app/graph-data

COPY --from=build-backend /build/target/*.jar app.jar
COPY --from=build-frontend /build/dist /app/static

USER app
EXPOSE 8080

# Graphs live on the heap: let it use most of the container's memory (the JVM default is 25%)
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"

ENTRYPOINT ["java", "-jar", "app.jar"]
