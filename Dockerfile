FROM docker.io/library/eclipse-temurin:25.0.5.1_2-jre-noble@sha256:334f294a3edd3fc7c2a7b12ed0f4b3f43c2e9bd39de2867996b4ae6a652721bf
LABEL org.opencontainers.image.title="API2Agent" org.opencontainers.image.description="API2Agent production runtime"
WORKDIR /opt/api2agent
COPY --chmod=0444 api2agent-cli/target/api2agent-cli-0.1.0-SNAPSHOT-exec.jar api2agent.jar
USER 10001:10001
EXPOSE 8080
HEALTHCHECK --interval=10s --timeout=3s --start-period=30s --retries=3 CMD ["java", "-jar", "/opt/api2agent/api2agent.jar", "health", "--port", "8080"]
ENTRYPOINT ["java", "-jar", "/opt/api2agent/api2agent.jar"]
CMD ["serve", "--package", "/opt/api2agent/package", "--secrets", "/run/secrets", "--bind", "0.0.0.0", "--port", "8080"]
