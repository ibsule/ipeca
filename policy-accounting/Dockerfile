FROM eclipse-temurin:25-jdk AS build
WORKDIR /workspace

COPY . .
RUN chmod +x mvnw \
    && ./mvnw -B -Dmaven.test.skip=true package

FROM eclipse-temurin:25-jre
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /app

COPY --from=build --chown=10001:10001 \
    /workspace/target/*.jar application.jar

USER 10001:10001
ENTRYPOINT ["java", "-jar", "/app/application.jar"]
