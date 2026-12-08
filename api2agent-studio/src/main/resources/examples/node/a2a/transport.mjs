import { randomUUID, timingSafeEqual } from "node:crypto";
import { createServer } from "node:http";
import { AgentCard, Role, SendMessageRequest, SendMessageResponse } from "@a2a-js/sdk";
import { isObject, parseInput, readBody, replaceMe } from "./support.mjs";

function requiredAuthorization(protectedOperation) {
  if (!protectedOperation) return null;
  const token = process.env.AGENT_ACCESS_TOKEN ?? replaceMe;
  if (!/^[A-Za-z0-9._~+/-]{32,256}$/.test(token)) {
    throw new Error("Set AGENT_ACCESS_TOKEN to a valid bearer token.");
  }
  return Buffer.from("Bearer " + token);
}

function authorized(supplied, expected) {
  if (!expected) return true;
  if (supplied?.length !== 1) return false;
  const value = Buffer.from(supplied[0], "latin1");
  return value.length === expected.length && timingSafeEqual(value, expected);
}

function invocation(payload, skill) {
  const { message, configuration } = SendMessageRequest.fromJSON(payload);
  const raw = payload.message;
  if (message.role !== Role.ROLE_USER || typeof raw.messageId !== "string" || !raw.messageId.trim()
      || message.taskId || message.parts.length !== 1 || message.parts[0].content?.$case !== "data"
      || !Array.isArray(raw.parts) || Object.keys(raw.parts[0]).some(key => key !== "data")) throw new TypeError();
  const modes = configuration?.acceptedOutputModes;
  if (configuration?.taskPushNotificationConfig || (modes?.length && !modes.includes("application/json"))) {
    throw new TypeError();
  }
  const data = raw.parts[0].data;
  if (!isObject(data) || Object.keys(data).length !== 2 || data.operation !== skill.id
      || !isObject(data.arguments)) throw new TypeError();
  return { contextId: message.contextId || randomUUID(), args: data.arguments };
}

export function serve(card, invoke, protectedOperation) {
  const authorization = requiredAuthorization(protectedOperation);
  const server = createServer({ requestTimeout: 5000, headersTimeout: 5000 }, async (request, response) => {
    function reply(code, body, media = "application/json") {
      response.writeHead(code, { "Content-Type": media });
      response.end(JSON.stringify(body));
    }
    function error(code, status, message) {
      reply(code, { error: { code, status, message } });
    }

    if (request.headersDistinct.host?.length !== 1 || request.headers.host !== "127.0.0.1:8080"
        || request.headers.origin !== undefined) return error(403, "PERMISSION_DENIED", "Use the local agent address.");
    if (!authorized(request.headersDistinct.authorization, authorization)) {
      return error(401, "UNAUTHENTICATED", "Supply the agent bearer token.");
    }
    if (request.method === "GET" && request.url === "/.well-known/agent-card.json") {
      return reply(200, AgentCard.toJSON(card));
    }
    if (request.method !== "POST" || request.url !== "/message:send") return error(404, "NOT_FOUND", "Unknown route.");
    const media = request.headers["content-type"]?.split(";")[0].trim().toLowerCase();
    if (!["application/json", "application/a2a+json"].includes(media)) return error(415, "INVALID_ARGUMENT", "Send JSON.");
    if (request.headers["a2a-version"] !== "1.0") return error(400, "INVALID_ARGUMENT", "Use A2A-Version 1.0.");

    let pending, contextId;
    try {
      const input = invocation(parseInput(await readBody(request)), card.skills[0]);
      contextId = input.contextId;
      pending = invoke(input.args);
    } catch {
      return error(400, "INVALID_ARGUMENT", "Send one user data part with valid arguments.");
    }
    try {
      const result = await pending;
      const message = { messageId: randomUUID(), contextId, role: "ROLE_AGENT", parts: [{ data: result }] };
      reply(200, SendMessageResponse.toJSON(SendMessageResponse.fromJSON({ message })), media);
    } catch {
      error(502, "UNAVAILABLE", "The upstream API did not return an approved response.");
    }
  });
  server.listen(8080, "127.0.0.1");
}
