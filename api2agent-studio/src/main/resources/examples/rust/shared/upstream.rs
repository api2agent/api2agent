use crate::{LIMIT, SAFE_INTEGER, SERVER, request::{OperationRequest, PreparedRequest}};
use reqwest::{Client, Url, header, header::HeaderMap};
use serde_json::{Map, Value, json, value::RawValue};
use std::{collections::BTreeMap, env, io, net::Ipv4Addr, sync::Arc, time::Duration};

pub const JSON: &str = "application/json";
const RULES: &str = @@RULES_TEXT@@;
const OUTPUTS: &str = @@OUTPUTS_TEXT@@;

#[derive(Clone)]
pub struct Upstream {
    client: Client,
    operation: Arc<OperationRequest>,
    path_rules: Arc<Map<String, Value>>,
}

impl Upstream {
    pub fn configure(check_caller: bool) -> io::Result<(Self, Option<Arc<str>>)> {
        let origin = upstream_origin()?;
        let (operation, authorization) = OperationRequest::configure(
            origin.clone(), is_loopback_http(&origin), check_caller,
        )?;
        let client = upstream_client(&origin).ok_or_else(|| io::Error::other(
            "Use loopback HTTP or set AGENT_UPSTREAM_PEERS to approved public IPv4 addresses. Remote HTTP also requires AGENT_ALLOW_REMOTE_HTTP=true.",
        ))?;
        let path_rules = serde_json::from_str(RULES)
            .map_err(|_| io::Error::other("Invalid generated REST operation."))?;
        Ok((Self { client, operation: Arc::new(operation), path_rules: Arc::new(path_rules) }, authorization))
    }

    pub fn prepare(&self, arguments: Map<String, Value>, allow_wide_integer_text: bool) -> Option<PreparedRequest> {
        self.operation.prepare(arguments, &self.path_rules, |value, rule| {
            path_value(value, rule, allow_wide_integer_text)
        })
    }

    pub async fn invoke(&self, prepared: PreparedRequest) -> Option<Value> {
        let mut request = self.client
            .request(self.operation.method.clone(), prepared.url)
            .headers(self.operation.headers.clone())
            .header(header::ACCEPT, JSON);
        if let Some((media, body)) = prepared.body {
            request = request.header(header::CONTENT_TYPE, media).body(body);
        }
        project(request.send().await.ok()?).await
    }
}

pub fn single_header<'a>(headers: &'a HeaderMap, key: &str) -> Option<&'a str> {
    let mut values = headers.get_all(key).iter();
    let first = values.next()?.to_str().ok()?;
    values.next().is_none().then_some(first)
}

pub fn media_type(headers: &HeaderMap) -> Option<&'static str> {
    let media = single_header(headers, "content-type")?.split(';').next()?.trim();
    [JSON, "application/a2a+json"].into_iter().find(|kind| media.eq_ignore_ascii_case(kind))
}

fn path_value(value: &Value, rule: &Value, allow_wide_integer_text: bool) -> Option<String> {
    if let Some(kind) = rule.get("type") {
        let text = value.as_str()?;
        return (kind == "string" && safe_segment(text) && !matches!(text, "." | ".."))
            .then(|| text.to_string());
    }
    let number = if let Some(text) = value.as_str().filter(|_| allow_wide_integer_text) {
        let n = text.parse::<i64>().ok()?;
        if text != n.to_string() && text != "-0" {
            return None;
        }
        n
    } else {
        safe_integer(value)?
    };
    let minimum = rule.get("minimum")?.as_str()?.parse::<i64>().ok()?;
    let maximum = rule.get("maximum")?.as_str()?.parse::<i64>().ok()?;
    (minimum..=maximum).contains(&number).then(|| number.to_string())
}

fn safe_segment(text: &str) -> bool {
    (1..=128).contains(&text.len())
        && text.bytes().all(|byte| byte.is_ascii_alphanumeric() || b"._~-".contains(&byte))
}

fn safe_map_key(key: &str) -> bool {
    if !safe_segment(key) || matches!(key, "__proto__" | "constructor" | "prototype") {
        return false;
    }
    let key = key.to_ascii_lowercase();
    if ["authorization", "credential", "passcode", "password", "secret", "token", "cookie"]
        .into_iter().any(|term| key.contains(term)) {
        return false;
    }
    !["api", "private"].into_iter().any(|prefix| {
        key.match_indices(prefix).any(|(index, _)| {
            let tail = &key[index + prefix.len()..];
            tail.starts_with("key") || tail.get(1..).is_some_and(|rest| rest.starts_with("key"))
        })
    })
}

fn project_integer_map(bytes: &[u8]) -> Option<Value> {
    let entries: BTreeMap<String, &RawValue> = serde_json::from_slice(bytes).ok()?;
    let selected = entries.into_iter().filter_map(|(key, value)| {
        let number = value.get().parse::<i32>().ok()?;
        safe_map_key(&key).then(|| (key, Value::from(number)))
    });
    Some(Value::Object(selected.collect()))
}

fn safe_integer(value: &Value) -> Option<i64> {
    value.as_i64().filter(|n| n.unsigned_abs() <= SAFE_INTEGER)
}

fn matches_type(value: &Value, kind: &Value) -> bool {
    match kind.as_str() {
        Some("string") => value.is_string(),
        Some("integer") => safe_integer(value).is_some(),
        Some("number") => value.is_number(),
        Some("boolean") => value.is_boolean(),
        Some("null") => value.is_null(),
        _ => false,
    }
}

async fn project(mut response: reqwest::Response) -> Option<Value> {
    let status = response.status();
    if !status.is_success() { return None; }
    let outputs: Value = serde_json::from_str(OUTPUTS).ok()?;
    let rule = outputs.get(status.as_str())?;
    let integer_map = rule == "int32-map";
    let allow_body = rule == "undeclared" && is_loopback_http(response.url())
        && env::var("AGENT_ALLOW_UNDECLARED_RESPONSE").as_deref() == Ok("true");
    if !allow_body && !integer_map && (rule == "undeclared" || rule.as_object()?.is_empty()) {
        return Some(json!({"httpStatus": status.as_u16()}));
    }
    if media_type(response.headers()) != Some(JSON) || response.headers().contains_key(header::CONTENT_ENCODING) {
        return None;
    }
    let mut bytes = Vec::new();
    while let Some(chunk) = response.chunk().await.ok()? {
        if bytes.len() + chunk.len() > LIMIT { return None; }
        bytes.extend_from_slice(&chunk);
    }
    if integer_map { return project_integer_map(&bytes); }
    let body: Value = serde_json::from_slice(&bytes).ok()?;
    if allow_body { return Some(body); }
    if let Some(fields) = rule.get("$array").filter(|fields| fields.is_object()) {
        let items = body.as_array()?.iter().cloned()
            .map(|item| project_fields(item, fields)).collect::<Option<Vec<_>>>()?;
        return Some(Value::Array(items));
    }
    project_fields(body, rule)
}

fn project_fields(body: Value, rule: &Value) -> Option<Value> {
    let Value::Object(mut data) = body else { return None };
    data.retain(|key, value| rule.get(key).is_some_and(|kind| matches_type(value, kind)));
    Some(Value::Object(data))
}

fn upstream_origin() -> io::Result<Url> {
    if !SERVER.is_empty() {
        return Url::parse(SERVER).map_err(|_| io::Error::other("Invalid generated REST operation."));
    }
    env::var("AGENT_UPSTREAM_ORIGIN")
        .ok()
        .and_then(|setting| parse_origin_setting(setting.trim()))
        .ok_or_else(|| {
            io::Error::other("Set AGENT_UPSTREAM_ORIGIN to an HTTP or HTTPS origin with only the host and optional port.")
        })
}

fn parse_origin_setting(setting: &str) -> Option<Url> {
    let (scheme, authority) = setting.strip_suffix('/').unwrap_or(setting).split_once("://")?;
    if !matches!(scheme, "http" | "https") {
        return None;
    }
    let host = match authority.split_once(':') {
        Some((host, port)) => {
            let number = port.parse::<u16>().ok()?;
            if number == 0 || port != number.to_string() {
                return None;
            }
            host
        }
        None => authority,
    };
    let loopback = scheme == "http" && (host.eq_ignore_ascii_case("localhost") || host == "127.0.0.1");
    if !loopback && !is_dns_host(host) {
        return None;
    }
    Url::parse(setting).ok()
}

fn is_dns_host(host: &str) -> bool {
    let Some((_, suffix)) = host.rsplit_once('.') else { return false; };
    host.len() <= 253 && suffix.starts_with(|c: char| c.is_ascii_alphabetic())
        && host.split('.').all(|label| {
            label.len() <= 63
                && label.starts_with(|c: char| c.is_ascii_alphanumeric())
                && label.ends_with(|c: char| c.is_ascii_alphanumeric())
                && label.bytes().all(|byte| byte.is_ascii_alphanumeric() || byte == b'-')
        })
}

fn upstream_client(origin: &Url) -> Option<Client> {
    let host = origin.host_str()?;
    if !origin.username().is_empty() || origin.password().is_some() {
        return None;
    }
    let peers = if is_loopback_http(origin) {
        vec![Ipv4Addr::LOCALHOST]
    } else {
        let allowed_scheme = origin.scheme() == "https"
            || (origin.scheme() == "http" && env::var("AGENT_ALLOW_REMOTE_HTTP").as_deref() == Ok("true"));
        if !allowed_scheme || !origin.domain().is_some_and(|host| host.contains('.')) {
            return None;
        }
        let setting = env::var("AGENT_UPSTREAM_PEERS").ok()?;
        if setting.len() > 256 { return None; }
        setting.split(',').map(|s| s.trim().parse().ok().filter(public_peer)).collect::<Option<Vec<_>>>()?
    };
    let addresses = peers.into_iter().map(|ip| (ip, 0).into()).collect::<Vec<_>>();
    Client::builder()
        .no_proxy()
        .resolve_to_addrs(host, &addresses)
        .redirect(reqwest::redirect::Policy::none())
        .retry(reqwest::retry::never())
        .connect_timeout(Duration::from_secs(3))
        .timeout(Duration::from_secs(5))
        .build()
        .ok()
}

fn is_loopback_http(origin: &Url) -> bool {
    origin.scheme() == "http" && matches!(origin.host_str(), Some("localhost" | "127.0.0.1"))
}

fn public_peer(ip: &Ipv4Addr) -> bool {
    !ip.is_private() && !ip.is_link_local() && !ip.is_documentation()
        && !matches!(ip.octets(),
            [0 | 127 | 224..=255, ..] | [100, 64..=127, ..] | [168, 63, 129, 16] |
            [192, 0, 0, _] | [192, 88, 99, _] | [198, 18..=19, ..])
}
