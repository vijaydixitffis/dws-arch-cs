FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src ./src
RUN mvn -q -B package -DskipTests

FROM eclipse-temurin:21-jre
WORKDIR /app
RUN useradd -r -u 1001 arb && mkdir -p /data/uploads && chown -R arb /data
COPY --from=build /src/target/arb-ai-agent.jar /app/app.jar
USER arb
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
