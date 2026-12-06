FROM maven:3.9.9-eclipse-temurin-21-alpine AS builder
WORKDIR /build

COPY pom.xml .
COPY src ./src
RUN mvn -B -q package -DskipTests

FROM builder AS test-builder
COPY tests ./tests
COPY data ./data
COPY config ./config
RUN mvn -B -q test-compile -Dtest=SelfCheckTest surefire:test

FROM eclipse-temurin:21.0.6_7-jre-alpine AS runtime
WORKDIR /app

COPY --from=builder /build/target/bondforge.jar /app/bondforge.jar
COPY data /app/data
COPY config /app/config

ENTRYPOINT ["java", "-jar", "/app/bondforge.jar"]
CMD ["selfcheck"]
