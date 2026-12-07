# Une seule image de construction pour les trois services.
#   docker build --build-arg MODULE=philosopher-service -t philo/philosopher-service:1.0 .
FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY .mvn .mvn
COPY mvnw pom.xml ./
COPY common common
COPY monitor-service monitor-service
COPY supervisor-service supervisor-service
COPY philosopher-service philosopher-service
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -q -DskipTests package

FROM eclipse-temurin:21-jre
ARG MODULE
WORKDIR /app
COPY --from=build /src/${MODULE}/target/${MODULE}-1.0.0.jar app.jar
# utilisateur non root
RUN useradd --system --uid 1001 app
USER app
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
