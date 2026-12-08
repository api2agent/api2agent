import { AgentCard } from "@a2a-js/sdk";
import { prepareRequest, readApi, resolveOrigin, upstreamHeaders } from "./support.mjs";
import { serve } from "./transport.mjs";

const upstream = resolveOrigin(@@SERVER@@);
const profile = JSON.parse(@@REQUEST_TEXT@@);
const credentialHeaders = upstreamHeaders(upstream, @@KEY_HEADER@@, profile);
const skill = { id: @@ID@@, name: @@SUMMARY@@, description: @@SUMMARY@@, tags: ["rest"] };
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
  const request = prepareRequest(@@PATH@@, JSON.parse(@@RULES_TEXT@@), profile, args, true);
  return readApi(@@METHOD@@, upstream, request, JSON.parse(@@OUTPUTS_TEXT@@), credentialHeaders);
}, Boolean(profile.callerProtected));
