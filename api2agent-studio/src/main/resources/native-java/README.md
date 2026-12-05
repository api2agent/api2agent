# Java A2A agent

This local Spring application uses the official A2A Java SDK and exposes the selected OpenAPI reads through A2A 1.0 HTTP+JSON.

1. Install Java 25 and Maven.
2. @@UPSTREAM_SETUP@@
3. Run this command in the extracted project.

       mvn spring-boot:run

Fetch the Agent Card.

    curl http://127.0.0.1:8080/.well-known/agent-card.json

Send the example request with curl (use curl.exe in Windows PowerShell).

    curl -H "A2A-Version: 1.0" -H "Content-Type: application/a2a+json" --data-binary "@request.json" http://127.0.0.1:8080/message:send

Edit request.json to change the operation or supply its integer path arguments. For integers outside the safe JSON number range, put the decimal value in quotes. The structured data part is this agent's convention for selecting the REST operation.

The agent also accepts application/json. It responds directly to messages and does not create tasks.

Build an executable JAR with Maven.

    mvn package
    java -jar target/rest-a2a-agent-1.0.0.jar

Keep the agent on loopback for local testing. Use Studio Pro to review credentials, response fields and access for production.
