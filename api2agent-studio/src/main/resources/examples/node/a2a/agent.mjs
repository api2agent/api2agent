import { AgentCard } from "@a2a-js/sdk";
import { readApi, requestPath, resolveOrigin } from "./support.mjs";
import { serve } from "./transport.mjs";

const upstream = resolveOrigin(@@SERVER@@);
const skill = { id: @@ID@@, name: @@SUMMARY@@, description: @@SUMMARY@@, tags: ["rest-read"] };
const card = AgentCard.fromJSON({
  name: @@TITLE@@,
  description: skill.description,
  version: "1.0.0",
  supportedInterfaces: [
    { url: "http://127.0.0.1:8080", protocolBinding: "HTTP+JSON", protocolVersion: "1.0" }
  ],
  capabilities: {},
  defaultInputModes: ["application/json"],
  defaultOutputModes: ["application/json"],
  skills: [skill]
});

serve(card, args => {
  const path = requestPath(@@PATH@@, JSON.parse(@@RULES_TEXT@@), args, true);
  return readApi(@@METHOD@@, upstream, path, JSON.parse(@@OUTPUTS_TEXT@@));
});
