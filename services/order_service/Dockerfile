FROM maven:3.9.11-eclipse-temurin-21 AS build
WORKDIR /workspace
COPY services/order_service/pom.xml services/order_service/pom.xml
COPY services/order_service/src services/order_service/src
RUN mvn -B -Psandbox -f services/order_service/pom.xml -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app
RUN useradd --system --uid 10001 --create-home appuser
COPY --from=build --chown=appuser:appuser /workspace/services/order_service/target/order-service-0.1.0-SNAPSHOT.jar /app/app.jar
USER appuser
EXPOSE 8082
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
