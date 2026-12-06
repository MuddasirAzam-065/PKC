# Builds and runs Pak Constituent Connect in a container (used by Render).
# Stage 1: compile the code into the runnable jar
FROM eclipse-temurin:17-jdk AS build
WORKDIR /src
COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN chmod +x mvnw && ./mvnw -q -B dependency:go-offline
COPY src src
RUN ./mvnw -q -B -DskipTests package

# Stage 2: run only the jar on a small Java runtime
FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /src/target/pak-constituent-connect.jar app.jar
# no browser on a server; keep memory inside the free plan's 512 MB
ENV PCC_OPEN_BROWSER=false \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=65 -XX:+UseSerialGC -Xss512k -XX:TieredStopAtLevel=1 -Djava.awt.headless=true"
EXPOSE 8080
CMD ["java", "-jar", "app.jar"]
