import { readFileSync, writeFileSync } from "node:fs";
import { createServer, request } from "node:http";
import { join } from "node:path";

const directory = process.argv[2];
const fixture = JSON.parse(readFileSync(join(directory, "fixture.json"), "utf8"));
const target = new URL(fixture.endpoint);
if (target.protocol !== "http:" || target.hostname !== "127.0.0.1" || target.pathname !== "/mcp" || !target.port) {
    throw new Error("A loopback MCP fixture is required.");
}

const proxy = createServer((incoming, outgoing) => {
    if (incoming.url !== "/mcp") {
        outgoing.writeHead(404).end();
        return;
    }
    const forwarded = request(target, {
        method: incoming.method,
        headers: { ...incoming.headers, host: target.host, authorization: fixture.conformance },
    }, (response) => {
        outgoing.writeHead(response.statusCode, response.headers);
        response.pipe(outgoing);
    });
    forwarded.on("error", () => {
        outgoing.writeHead(502).end();
    });
    incoming.pipe(forwarded);
});
proxy.listen(0, "127.0.0.1", () => {
    writeFileSync(join(directory, "proxy-url"), `http://127.0.0.1:${proxy.address().port}/mcp`);
});
setTimeout(() => proxy.close(), 240000).unref();
