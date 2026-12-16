# Runs a jar built beforehand (./mvnw package). Build context: this folder with comms-service-0.0.1-SNAPSHOT.jar and the
# repo's templates/ copied next to the Dockerfile.
FROM eclipse-temurin:21-jre

ENV TZ=Asia/Ho_Chi_Minh \
    JAVA_OPTS="-XX:MaxRAMPercentage=75" \
    TEMPLATE_DIR=/app/templates \
    FILES_DIR=/app/files

WORKDIR /app
COPY comms-service-0.0.1-SNAPSHOT.jar app.jar
COPY templates/ templates/
RUN mkdir -p /app/files && chown ubuntu:ubuntu /app/files

# The base image's non-root user (uid 1000).
USER ubuntu
EXPOSE 8081

HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=3 \
  CMD curl -fs http://127.0.0.1:8081/actuator/health || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
