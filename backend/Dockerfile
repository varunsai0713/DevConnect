# Stage 1: Build Spring Boot JAR using Java 17 and Maven Wrapper
FROM eclipse-temurin:17-jdk-jammy AS build
WORKDIR /app

COPY backend/mvnw backend/pom.xml ./
COPY backend/.mvn ./.mvn
RUN sed -i 's/\r$//' mvnw && chmod +x mvnw && ./mvnw -B dependency:go-offline

COPY backend/src ./src
RUN ./mvnw -B package -DskipTests

# Stage 2: Minimal Java 17 JRE runtime
FROM eclipse-temurin:17-jre-jammy
WORKDIR /app

RUN addgroup --system appgroup && adduser --system --ingroup appgroup appuser
COPY --from=build /app/target/backend-0.0.1-SNAPSHOT.jar devconnect.jar
RUN chown appuser:appgroup devconnect.jar

USER appuser
ENV PORT=8080
EXPOSE 8080

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -Dserver.port=${PORT} -jar devconnect.jar"]
