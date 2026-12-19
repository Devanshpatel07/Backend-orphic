# ---------- Build stage ----------
FROM maven:3.9-eclipse-temurin-21-alpine AS build
WORKDIR /app

# Download dependencies first (cached between builds when pom.xml is unchanged)
COPY pom.xml .
RUN mvn -B -q dependency:go-offline

COPY src ./src
# maven.test.skip skips compiling AND running tests (faster, less memory)
RUN mvn -B -q clean package -Dmaven.test.skip=true && \
    java -Djarmode=layertools -jar target/*.jar extract --destination target/extracted

# ---------- Run stage ----------
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
COPY --from=build /app/target/extracted/dependencies/ ./
COPY --from=build /app/target/extracted/spring-boot-loader/ ./
COPY --from=build /app/target/extracted/snapshot-dependencies/ ./
COPY --from=build /app/target/extracted/application/ ./

ENV SPRING_PROFILE=prod
# Fit comfortably in 512 MB cloud containers (Railway / Render) and speed up cold boot
ENV JAVA_OPTS="-Xms64m -Xmx256m -XX:MaxMetaspaceSize=160m -XX:+UseSerialGC -Xss512k -XX:TieredStopAtLevel=1 -Djava.security.egd=file:/dev/./urandom"

EXPOSE 8080
# Railway / Render inject $PORT; Spring reads it via server.port=${PORT:8080}
ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS org.springframework.boot.loader.launch.JarLauncher"]
