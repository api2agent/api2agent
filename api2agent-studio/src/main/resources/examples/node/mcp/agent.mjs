import { Readable } from "node:stream";
import { Server } from "@modelcontextprotocol/sdk/server/index.js";
import { StdioServerTransport } from "@modelcontextprotocol/sdk/server/stdio.js";
import { CallToolRequestSchema, ListToolsRequestSchema } from "@modelcontextprotocol/sdk/types.js";
import { isObject, limit, parseInput, prepareRequest, readApi, resolveOrigin, upstreamHeaders } from "./support.mjs";

const upstream = resolveOrigin(@@SERVER@@);
const profile = JSON.parse(@@REQUEST_TEXT@@);
const credentialHeaders = upstreamHeaders(upstream, @@KEY_HEADER@@, profile);
const tool = { name: @@ID@@, description: @@SUMMARY@@, inputSchema: JSON.parse(@@SCHEMA_TEXT@@) };
const server = new Server({ name: @@TITLE@@, version: "1.0.0" }, { capabilities: { tools: {} } });

server.setRequestHandler(ListToolsRequestSchema, async () => ({ tools: [tool] }));
server.setRequestHandler(CallToolRequestSchema, async ({ params }) => {
  try {
    if (params.name !== tool.name) throw new TypeError();
    const request = prepareRequest(@@PATH@@, JSON.parse(@@RULES_TEXT@@), profile, params.arguments ?? {});
    const result = await readApi(@@METHOD@@, upstream, request, JSON.parse(@@OUTPUTS_TEXT@@), credentialHeaders);
    const content = [{ type: "text", text: JSON.stringify(result) }];
    return isObject(result) && !Object.hasOwn(result, "__proto__") ? { content, structuredContent: result } : { content };
  } catch {
    return { isError: true, content: [{ type: "text", text: "Invalid call or unapproved API response." }] };
  }
});

async function* boundedInput() {
  let pending = Buffer.alloc(0);
  for await (const chunk of process.stdin) {
    pending = Buffer.concat([pending, chunk]);
    let end;
    while ((end = pending.indexOf(10)) >= 0) {
      if (end >= limit) return;
      try {
        const message = parseInput(pending.subarray(0, end));
        if (message.method === "tools/call" && Object.hasOwn(message.params?.arguments ?? {}, "__proto__")) {
          message.params.arguments = [];
        }
        yield Buffer.from(JSON.stringify(message) + "\n");
      } catch {
        yield Buffer.from("\n");
      }
      pending = pending.subarray(end + 1);
    }
    if (pending.length >= limit) return;
  }
}

await server.connect(new StdioServerTransport(Readable.from(boundedInput()), process.stdout, { maxBufferSize: limit }));
