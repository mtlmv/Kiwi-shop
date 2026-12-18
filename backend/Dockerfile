FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
COPY src ./src
RUN mvn -B -DskipTests package
FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S kiwi && adduser -S kiwi -G kiwi
WORKDIR /app
COPY --from=build /build/target/kiwi-backend-*.jar app.jar
USER kiwi
EXPOSE 8080
ENTRYPOINT ["java","-XX:MaxRAMPercentage=65","-XX:ActiveProcessorCount=2","-jar","app.jar"]
