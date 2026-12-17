FROM maven:3.9.11-eclipse-temurin-21 AS build
WORKDIR /workspace
COPY services/payment_processing/pom.xml services/payment_processing/pom.xml
COPY services/payment_processing/src services/payment_processing/src
RUN mvn -B -Psandbox -f services/payment_processing/pom.xml -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app
RUN useradd --system --uid 10001 --create-home appuser
COPY --from=build --chown=appuser:appuser /workspace/services/payment_processing/target/payment-service-0.1.0-SNAPSHOT.jar /app/app.jar
USER appuser
EXPOSE 8083
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
