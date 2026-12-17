FROM maven:3.9.11-eclipse-temurin-21 AS build
WORKDIR /workspace
COPY services/contributor_service/pom.xml services/contributor_service/pom.xml
COPY services/contributor_service/src services/contributor_service/src
RUN mvn -B -Psandbox -f services/contributor_service/pom.xml -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app
RUN useradd --system --uid 10001 --create-home appuser
COPY --from=build --chown=appuser:appuser /workspace/services/contributor_service/target/contributor-service-0.1.0-SNAPSHOT.jar /app/app.jar
USER appuser
EXPOSE 8081
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
