import http from "node:http";
import https from "node:https";
import { isIPv4 } from "node:net";

export const limit = 65536;
export const isObject = value => value !== null && typeof value === "object" && !Array.isArray(value);
const dnsHost = /^(?:[a-z0-9](?:[a-z0-9-]*[a-z0-9])?\.)+[a-z](?:[a-z0-9-]*[a-z0-9])?$/;
const safeSegment = /^[A-Za-z0-9._~-]{1,128}$/;
const credentialField = /authorization|credential|passcode|password|secret|token|cookie|api.?key|private.?key/i;
const prototypeFields = new Set(["__proto__", "constructor", "prototype"]);
export const replaceMe = "REPLACE_ME";
const methods = new Set(["GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"]);
const isoDate = /^[0-9]{4}-[0-9]{2}-[0-9]{2}$/;
const isoDateTime = /^([0-9]{4}-[0-9]{2}-[0-9]{2})[Tt](?:[01][0-9]|2[0-3]):[0-5][0-9]:[0-5][0-9](?:\.[0-9]{1,9})?(?:[Zz]|[+-](?:(?:0[0-9]|1[0-7]):[0-5][0-9]|18:00))$/;
const uriStart = /^[A-Za-z][A-Za-z0-9+.-]*:[^#]/;
const uriInvalid = /[^!-~]|[<>"{}|\\^\x60]|%(?![0-9a-fA-F]{2})/;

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

function credential(setting, required, pattern) {
  const value = process.env[setting] ?? replaceMe;
  if (value === "" || value === replaceMe) {
    if (!required) return undefined;
  } else if (pattern.test(value)) {
    return value;
  }
  throw new Error("Set " + setting + " to a valid upstream credential.");
}

export function upstreamHeaders(server, keyHeader, profile) {
  const origin = new URL(server);
  if (profile.sensitive) {
    if (process.env.AGENT_ALLOW_SENSITIVE_OPERATIONS !== "true") {
      throw new Error("Set AGENT_ALLOW_SENSITIVE_OPERATIONS=true to run this operation.");
    }
    if (origin.protocol !== "https:" && !loopbackHttp(origin)) {
      throw new Error("Sensitive operations require HTTPS outside loopback.");
    }
  }
  const headers = Object.create(null);
  if (keyHeader || profile.bearer || profile.requiresHttps) {
    if (origin.protocol !== "https:" || !dnsHost.test(origin.hostname)) {
      throw new Error("A protected operation requires an HTTPS DNS origin.");
    }
  }
  if (keyHeader) headers[keyHeader] = credential("AGENT_UPSTREAM_API_KEY", true, /^[!-~]{1,2048}$/);
  if (profile.bearer) {
    const token = credential("AGENT_UPSTREAM_ACCESS_TOKEN", true, /^[A-Za-z0-9._~+/-]{1,2046}={0,2}$/);
    headers.Authorization = "Bearer " + token;
  }
  for (const [name, rule] of Object.entries(profile.headers ?? {})) {
    const value = credential(rule.setting, rule.required, /^[!-~]{1,2048}$/);
    if (value !== undefined) headers[name] = validateValue(value, rule.schema);
  }
  return headers;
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

function validateValue(value, schema) {
  const kind = schema.type;
  if (kind === "object") {
    const properties = schema.properties ?? {};
    if (!isObject(value) || Object.keys(value).some(key => !Object.hasOwn(properties, key))) throw new TypeError();
    const result = Object.create(null);
    const required = new Set(schema.required ?? []);
    for (const [name, rule] of Object.entries(properties)) {
      if (rule.setting) {
        if (Object.hasOwn(value, name)) throw new TypeError();
        const configured = credential(rule.setting, required.has(name), /^[!-~]{1,2048}$/);
        if (configured !== undefined) result[name] = validateValue(configured, rule);
      } else if (Object.hasOwn(value, name)) {
        result[name] = validateValue(value[name], rule);
      } else if (required.has(name)) {
        throw new TypeError();
      }
    }
    return result;
  }
  if (kind === "array") {
    if (!Array.isArray(value) || value.length < (schema.minItems ?? 0) || value.length > Math.min(512, schema.maxItems ?? 512)) {
      throw new TypeError();
    }
    return value.map(item => validateValue(item, schema.items));
  }
  if (!matches(value, kind) || schema.enum && !schema.enum.includes(value)) throw new TypeError();
  if (kind === "string") {
    const length = Array.from(value).length;
    if (length < (schema.minLength ?? 0) || length > Math.min(16384, schema.maxLength ?? 16384)
        || /[\x00-\x1f\x7f-\x9f]/.test(value)) throw new TypeError();
    if (schema.format) validateFormat(value, schema.format);
  }
  if (kind === "integer" || kind === "number") {
    if (value < (schema.minimum ?? -Infinity) || value > (schema.maximum ?? Infinity)) throw new TypeError();
    if (schema.format === "int32" && (value < -2147483648 || value > 2147483647)) throw new TypeError();
  }
  return value;
}

function validateFormat(value, format) {
  function validDate(day) {
    if (!isoDate.test(day)) return false;
    const parsed = new Date(day + "T00:00:00Z");
    return Number.isFinite(parsed.valueOf()) && parsed.toISOString().slice(0, 10) === day;
  }
  if (format === "date" && validDate(value)) return;
  if (format === "date-time") {
    const parts = isoDateTime.exec(value);
    if (parts && validDate(parts[1]) && Number.isFinite(Date.parse(value))) return;
  }
  if (format === "uri" && uriStart.test(value) && !uriInvalid.test(value)) {
    const uri = new URL(value);
    if (!["http:", "https:", "ftp:", "ws:", "wss:"].includes(uri.protocol) || /^[^:]+:\/\//.test(value)) return;
  }
  throw new TypeError();
}

function requestBody(rule, args) {
  if (!rule || !Object.hasOwn(args, "body")) {
    if (rule?.required) throw new TypeError();
    return {};
  }
  const media = rule.mediaType;
  let body;
  if (media === "application/octet-stream") {
    const input = args.body;
    if (typeof input !== "string" || input.length > limit) throw new TypeError();
    body = Buffer.from(input, "base64");
    if (body.toString("base64") !== input) throw new TypeError();
  } else {
    body = Buffer.from(JSON.stringify(validateValue(args.body, rule.schema)));
  }
  if (body.length > limit) throw new TypeError();
  return { body, media };
}

function encodeQuery(value) {
  return encodeURIComponent(value).replace(/[!'()*]/g, character =>
    "%" + character.charCodeAt(0).toString(16).toUpperCase());
}

export function prepareRequest(template, rules, profile, args, allowStrings = false) {
  if (!isObject(args)) throw new TypeError();
  const query = profile.query ?? {};
  const parameterRules = Object.entries(query);
  const names = new Set([
    ...Object.keys(rules), ...parameterRules.filter(([, rule]) => !rule.setting).map(([name]) => name),
    ...(profile.body ? ["body"] : [])
  ]);
  if (Object.keys(args).some(key => !names.has(key))) throw new TypeError();
  const pathArguments = Object.fromEntries(Object.keys(rules)
    .filter(key => Object.hasOwn(args, key)).map(key => [key, args[key]]));
  let path = requestPath(template, rules, pathArguments, allowStrings);
  const pairs = [];
  for (const [name, rule] of parameterRules) {
    const value = rule.setting ? credential(rule.setting, rule.required, /^[!-~]{1,2048}$/)
      : Object.hasOwn(args, name) ? args[name] : undefined;
    if (value === undefined) {
      if (rule.required) throw new TypeError();
      continue;
    }
    const validated = validateValue(value, rule.schema);
    const encoded = (Array.isArray(validated) ? validated : [validated]).map(encodeQuery);
    const values = rule.explode ? encoded : [encoded.join(",")];
    pairs.push(...values.map(item => encodeQuery(name) + "=" + item));
  }
  if (pairs.length) path += "?" + pairs.join("&");
  if (path.length > 8192) throw new TypeError();
  return { path, ...requestBody(profile.body, args) };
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
  if (isObject(fields?.$array)) {
    if (!Array.isArray(result)) throw new Error();
    return result.map(item => projectFields(item, fields.$array));
  }
  if (!isObject(result)) throw new Error();
  if (fields === "int32-map") return int32Map(result);
  return projectFields(result, fields);
}

function projectFields(result, fields) {
  if (!isObject(result)) throw new Error();
  const selected = Object.keys(fields).filter(key => Object.hasOwn(result, key) && matches(result[key], fields[key]));
  return Object.fromEntries(selected.map(key => [key, result[key]]));
}

export async function readApi(method, server, { path, body, media }, outputs, credentialHeaders) {
  if (!methods.has(method)) throw new Error();
  const origin = new URL(server);
  if (origin.username || origin.password) throw new Error();
  const secure = origin.protocol === "https:";
  const options = {
    hostname: approvedPeer(origin), port: origin.port || (secure ? 443 : 80), method, path,
    headers: { Host: origin.host, Accept: "application/json", ...credentialHeaders },
    servername: origin.hostname, rejectUnauthorized: true, agent: false, signal: AbortSignal.timeout(5000)
  };
  if (media) {
    options.headers["Content-Type"] = media;
    options.headers["Content-Length"] = body.length;
  }
  const response = await new Promise((resolve, reject) => {
    (secure ? https : http).request(options, resolve).on("error", reject).end(body);
  });
  try {
    return await project(response, outputs, loopbackHttp(origin));
  } finally {
    response.destroy();
  }
}
