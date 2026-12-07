import http from "node:http";
import https from "node:https";
import { isIPv4 } from "node:net";

export const limit = 65536;
export const isObject = value => value !== null && typeof value === "object" && !Array.isArray(value);
const dnsHost = /^(?:[a-z0-9](?:[a-z0-9-]*[a-z0-9])?\.)+[a-z](?:[a-z0-9-]*[a-z0-9])?$/;
const safeSegment = /^[A-Za-z0-9._~-]{1,128}$/;
const credentialField = /authorization|credential|passcode|password|secret|token|cookie|api.?key|private.?key/i;
const prototypeFields = new Set(["__proto__", "constructor", "prototype"]);

export function resolveOrigin(server) {
  if (server) return server;
  const configured = process.env.AGENT_UPSTREAM_ORIGIN ?? "";
  const match = /^(https?):\/\/([A-Za-z0-9.-]+)(?::([1-9][0-9]{0,4}))?\/?$/.exec(configured.trim());
  if (configured.length <= 512 && match) {
    const [, scheme, hostname, port] = match;
    const host = hostname.toLowerCase();
    const local = scheme === "http" && ["localhost", "127.0.0.1"].includes(host);
    if ((local || dnsHost.test(host)) && (!port || Number(port) <= 65535)) {
      return scheme + "://" + host + (port ? ":" + port : "");
    }
  }
  throw new Error("Set AGENT_UPSTREAM_ORIGIN to an HTTP or HTTPS origin.");
}

export function upstreamKeyHeaders(server, keyHeader) {
  if (!keyHeader) return {};
  const origin = new URL(server);
  if (origin.protocol !== "https:" || !dnsHost.test(origin.hostname)) {
    throw new Error("A protected operation requires an HTTPS DNS origin.");
  }
  const key = process.env.AGENT_UPSTREAM_API_KEY ?? "";
  if (!/^[!-~]{1,2048}$/.test(key)) throw new Error("Set AGENT_UPSTREAM_API_KEY to a valid API key.");
  return { [keyHeader]: key };
}

export function parseInput(bytes) {
  return parseIntegerValues(new TextDecoder("utf-8", { fatal: true }).decode(bytes));
}

function parseIntegerValues(text) {
  return JSON.parse(text, (key, value, context) => {
    if (typeof value === "number" && !/^-?[0-9]+$/.test(context.source)) return null;
    return value;
  });
}

export function requestPath(template, rules, args, allowStrings = false) {
  if (!isObject(args) || Object.keys(args).length !== Object.keys(rules).length) throw new TypeError();
  for (const [name, { type, minimum, maximum }] of Object.entries(rules)) {
    if (!Object.hasOwn(args, name)) throw new TypeError();
    const value = args[name];
    if (type === "string") {
      if (typeof value !== "string" || !safeSegment.test(value) || value === "." || value === "..") {
        throw new TypeError();
      }
      template = template.replaceAll("{" + name + "}", value);
      continue;
    }
    const decimal = allowStrings && typeof value === "string" && /^-?(0|[1-9][0-9]{0,18})$/.test(value);
    if (!(Number.isSafeInteger(value) || decimal)) throw new TypeError();
    const number = BigInt(value);
    if (number < BigInt(minimum) || number > BigInt(maximum)) throw new TypeError();
    template = template.replaceAll("{" + name + "}", String(number));
  }
  return template;
}

function publicPeer(ip) {
  if (!isIPv4(ip) || ip === "168.63.129.16") return false;
  const [a, b, c] = ip.split(".").map(Number);
  return a > 0 && a < 224 && a !== 10 && a !== 127
    && !(a === 100 && b >= 64 && b <= 127)
    && !(a === 169 && b === 254)
    && !(a === 172 && b >= 16 && b <= 31)
    && !(a === 192 && (b === 168 || (b === 0 && (c === 0 || c === 2)) || (b === 88 && c === 99)))
    && !(a === 198 && (b === 18 || b === 19 || (b === 51 && c === 100)))
    && !(a === 203 && b === 0 && c === 113);
}

function loopbackHttp(origin) {
  return origin.protocol === "http:" && ["localhost", "127.0.0.1"].includes(origin.hostname);
}

function approvedPeer(origin) {
  if (loopbackHttp(origin)) return "127.0.0.1";
  const remoteHttp = origin.protocol === "http:" && process.env.AGENT_ALLOW_REMOTE_HTTP === "true";
  const configured = process.env.AGENT_UPSTREAM_PEERS ?? "";
  if ((origin.protocol !== "https:" && !remoteHttp) || configured.length > 256) throw new Error();
  const peers = configured.split(",").map(ip => ip.trim());
  if (!peers.every(publicPeer)) throw new Error();
  return peers[0];
}

function matches(value, kind) {
  if (kind === "integer") return Number.isSafeInteger(value);
  if (kind === "number") return Number.isFinite(value);
  if (kind === "null") return value === null;
  return (kind === "string" || kind === "boolean") && typeof value === kind;
}

function int32Map(value) {
  return Object.fromEntries(Object.entries(value).filter(([key, item]) =>
    safeSegment.test(key) && !prototypeFields.has(key) && !credentialField.test(key)
    && Number.isInteger(item) && item >= -2147483648 && item <= 2147483647
  ));
}

export async function readBody(stream) {
  const chunks = [];
  let size = 0;
  for await (const chunk of stream) {
    size += chunk.length;
    if (size > limit) throw new RangeError();
    chunks.push(chunk);
  }
  return Buffer.concat(chunks);
}

async function project(response, outputs, local) {
  const status = response.statusCode;
  if (status < 200 || status >= 300 || !Object.hasOwn(outputs, status)) throw new Error();
  const fields = outputs[status];
  const enabled = local && process.env.AGENT_ALLOW_UNDECLARED_RESPONSE === "true";
  if (!Object.keys(fields).length || (fields === "undeclared" && !enabled)) return { httpStatus: status };
  const media = response.headers["content-type"]?.split(";")[0].trim().toLowerCase();
  if (media !== "application/json" || response.headers["content-encoding"]) throw new Error();
  const body = new TextDecoder("utf-8", { fatal: true }).decode(await readBody(response));
  const result = fields === "int32-map" ? parseIntegerValues(body) : JSON.parse(body);
  if (fields === "undeclared") return result;
  if (!isObject(result)) throw new Error();
  if (fields === "int32-map") return int32Map(result);
  const selected = Object.keys(fields).filter(key => Object.hasOwn(result, key) && matches(result[key], fields[key]));
  return Object.fromEntries(selected.map(key => [key, result[key]]));
}

export async function readApi(method, server, path, outputs, keyHeaders) {
  if (!["GET", "HEAD"].includes(method)) throw new Error();
  const origin = new URL(server);
  if (origin.username || origin.password) throw new Error();
  const secure = origin.protocol === "https:";
  const options = {
    hostname: approvedPeer(origin), port: origin.port || (secure ? 443 : 80), method, path,
    headers: { Host: origin.host, Accept: "application/json", ...keyHeaders },
    servername: origin.hostname, rejectUnauthorized: true, agent: false, signal: AbortSignal.timeout(5000)
  };
  const response = await new Promise((resolve, reject) => {
    (secure ? https : http).request(options, resolve).on("error", reject).end();
  });
  try {
    return await project(response, outputs, loopbackHttp(origin));
  } finally {
    response.destroy();
  }
}
