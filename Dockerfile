# Multi-stage reproducible build for ParVector — High-Precision Bond Pricing Engine
FROM maven:3.9.9-eclipse-temurin-21-alpine AS builder
WORKDIR /build
COPY pom.xml .
RUN mvn -B dependency:go-offline
COPY src ./src
RUN mvn -B clean package

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN addgroup -S parvector && adduser -S parvector -G parvector
COPY --from=builder /build/target/parvector-bond-engine.jar /app/parvector-bond-engine.jar
RUN chown -R parvector:parvector /app
USER parvector
EXPOSE 8080
ENTRYPOINT ["java", "-XX:+UseZGC", "-XX:+ZGenerational", "-jar", "/app/parvector-bond-engine.jar"]
CMD ["--batch"]
