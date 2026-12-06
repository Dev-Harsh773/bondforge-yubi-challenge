FROM maven:3.9.9-eclipse-temurin-21-alpine AS builder
WORKDIR /build

COPY pom.xml .
RUN mvn -B -q dependency:go-offline

COPY src ./src
COPY tests ./tests
COPY data ./data
COPY config ./config
RUN mvn -B -q package -Dtest=SelfCheckTest

FROM eclipse-temurin:21.0.6_7-jre-alpine AS runtime
WORKDIR /app

COPY --from=builder /build/target/bondforge.jar /app/bondforge.jar
COPY data /app/data
COPY config /app/config

ENTRYPOINT ["java", "-jar", "/app/bondforge.jar"]
CMD ["selfcheck"]
