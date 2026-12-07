use crate::{KEY_HEADER, OPERATION, PATH, SERVER, invoke};
use a2a::{
    AgentCard, AgentInterface, AgentSkill, Message, Part, PartContent, Role, SendMessageRequest,
    SendMessageResponse,
};
use axum::{
    Json, Router,
    body::to_bytes,
    extract::{Request, State},
    http::{HeaderMap, HeaderValue, StatusCode, header},
    middleware::{self, Next},
    response::{IntoResponse, Response},
    routing::{get, post},
};
use reqwest::{Client, Url};
use serde_json::{Value, json, value::RawValue};
use std::{collections::BTreeMap, env, hint::black_box, io, net::Ipv4Addr, sync::Arc, time::Duration};

const ADDRESS: &str = "127.0.0.1:8080";
const JSON: &str = "application/json";
const LIMIT: usize = 65536;
const SAFE_INTEGER: u64 = 9007199254740991;
const RULES: &str = @@RULES_TEXT@@;
const OUTPUTS: &str = @@OUTPUTS_TEXT@@;

#[derive(Clone)]
struct Upstream {
    client: Client,
    origin: String,
    api_key: Option<HeaderValue>,
}

pub async fn serve(title: &str, skill: AgentSkill) -> io::Result<()> {
    let origin = upstream_origin()?;
    let (api_key, authorization) = match protected_settings(&origin)? {
        Some((api_key, authorization)) => (Some(api_key), Some(authorization)),
        None => (None, None),
    };
    let client = upstream_client(&origin).ok_or_else(|| {
        io::Error::other(
            "Use loopback HTTP or set AGENT_UPSTREAM_PEERS to approved public IPv4 addresses. Remote HTTP also requires AGENT_ALLOW_REMOTE_HTTP=true.",
        )
    })?;
    let upstream = Upstream {
        client,
        origin: origin.as_str().trim_end_matches('/').into(),
        api_key,
    };
    let card = AgentCard {
        name: title.into(),
        description: skill.description.clone(),
        version: "1.0.0".into(),
        supported_interfaces: vec![AgentInterface::new(format!("http://{ADDRESS}"), "HTTP+JSON")],
        capabilities: Default::default(),
        default_input_modes: vec![JSON.into()],
        default_output_modes: vec![JSON.into()],
        skills: vec![skill],
        provider: None,
        documentation_url: None,
        icon_url: None,
        security_schemes: None,
        security_requirements: None,
        signatures: None,
    };
    let app = Router::new()
        .route("/.well-known/agent-card.json", get(async move || Json(card)))
        .route("/message:send", post(send_message))
        .layer(middleware::from_fn_with_state(authorization, local))
        .with_state(upstream);
    axum::serve(tokio::net::TcpListener::bind(ADDRESS).await?, app).await
}

fn error(code: StatusCode, status: &str, message: &str) -> Response {
    (code, Json(json!({"error": {"code": code.as_u16(), "status": status, "message": message}}))).into_response()
}

fn single_header<'a>(headers: &'a HeaderMap, key: &str) -> Option<&'a str> {
    let mut values = headers.get_all(key).iter();
    let first = values.next()?.to_str().ok()?;
    values.next().is_none().then_some(first)
}

async fn local(State(authorization): State<Option<Arc<str>>>, request: Request, next: Next) -> Response {
    if single_header(request.headers(), "host") != Some(ADDRESS)
        || request.headers().contains_key(header::ORIGIN)
        || request.uri().authority().is_some()
    {
        return error(StatusCode::FORBIDDEN, "PERMISSION_DENIED", "Use the local agent address.");
    }
    if let Some(expected) = authorization.as_deref()
        && !single_header(request.headers(), "authorization").is_some_and(|value| {
            authorization_matches(value.as_bytes(), expected.as_bytes())
        })
    {
        let mut response = error(StatusCode::UNAUTHORIZED, "UNAUTHENTICATED", "Supply the agent access token.");
        response.headers_mut().insert(header::WWW_AUTHENTICATE, HeaderValue::from_static("Bearer"));
        return response;
    }
    next.run(request).await
}

fn authorization_matches(value: &[u8], expected: &[u8]) -> bool {
    if value.len() != expected.len() {
        return false;
    }
    let difference = value.iter().zip(expected).fold(0, |diff, (actual, required)| {
        black_box(diff | (actual ^ required))
    });
    difference == 0
}

fn media_type(headers: &HeaderMap) -> Option<&'static str> {
    let media = single_header(headers, "content-type")?.split(';').next()?.trim();
    [JSON, "application/a2a+json"].into_iter().find(|kind| media.eq_ignore_ascii_case(kind))
}

async fn send_message(State(upstream): State<Upstream>, request: Request) -> Response {
    let Some(media) = media_type(request.headers()) else {
        return error(StatusCode::UNSUPPORTED_MEDIA_TYPE, "INVALID_ARGUMENT", "Send JSON.");
    };
    if single_header(request.headers(), "a2a-version") != Some("1.0") {
        return error(StatusCode::BAD_REQUEST, "INVALID_ARGUMENT", "Use A2A-Version 1.0.");
    }
    let body = tokio::time::timeout(Duration::from_secs(5), to_bytes(request.into_body(), LIMIT)).await;
    let Some((path, context)) = body.ok().and_then(Result::ok).and_then(|bytes| invocation(&bytes)) else {
        return error(StatusCode::BAD_REQUEST, "INVALID_ARGUMENT", "Send one user data part with valid arguments.");
    };
    let Some(data) = invoke(&upstream.client, &upstream.origin, &path, upstream.api_key.as_ref()).await else {
        return error(StatusCode::BAD_GATEWAY, "UNAVAILABLE", "The upstream API did not return an approved response.");
    };
    let mut reply = Message::new(Role::Agent, vec![Part::data(data)]);
    reply.context_id = Some(context);
    ([(header::CONTENT_TYPE, media)], Json(SendMessageResponse::Message(reply))).into_response()
}

fn invocation(bytes: &[u8]) -> Option<(String, String)> {
    let request: SendMessageRequest = serde_json::from_slice(bytes).ok()?;
    let message = request.message;
    if message.role != Role::User || message.message_id.trim().is_empty() || message.task_id.is_some() {
        return None;
    }
    if let Some(config) = request.configuration {
        let modes = config.accepted_output_modes.unwrap_or_default();
        if config.task_push_notification_config.is_some() || (!modes.is_empty() && !modes.iter().any(|m| m == JSON)) {
            return None;
        }
    }
    let [part] = message.parts.as_slice() else { return None };
    let PartContent::Data(data) = &part.content else { return None };
    if data.as_object()?.len() != 2 || data["operation"] != OPERATION {
        return None;
    }
    let arguments = data["arguments"].as_object()?;
    let rules: Value = serde_json::from_str(RULES).ok()?;
    if arguments.len() != rules.as_object()?.len() {
        return None;
    }
    let mut path = PATH.to_string();
    for (key, rule) in rules.as_object()? {
        let segment = path_value(arguments.get(key)?, rule)?;
        path = path.replace(&format!("{{{key}}}"), &segment);
    }
    let context = message.context_id.filter(|id| !id.trim().is_empty()).unwrap_or_else(a2a::new_context_id);
    Some((path, context))
}

fn path_value(value: &Value, rule: &Value) -> Option<String> {
    if let Some(kind) = rule.get("type") {
        let text = value.as_str()?;
        return (kind == "string" && safe_segment(text) && !matches!(text, "." | ".."))
            .then(|| text.to_string());
    }
    let number = if let Some(text) = value.as_str() {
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

pub async fn project(mut response: reqwest::Response) -> Option<Value> {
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
    let Value::Object(mut data) = body else { return None };
    data.retain(|key, value| rule.get(key).is_some_and(|kind| matches_type(value, kind)));
    Some(Value::Object(data))
}

fn protected_settings(origin: &Url) -> io::Result<Option<(HeaderValue, Arc<str>)>> {
    if KEY_HEADER.is_empty() {
        return Ok(None);
    }
    if origin.scheme() != "https" || parse_origin_setting(origin.as_str()).is_none() {
        return Err(io::Error::other("Protected reads require an HTTPS origin with a DNS host."));
    }
    let mut api_key = env::var("AGENT_UPSTREAM_API_KEY")
        .ok()
        .filter(|value| (1..=2048).contains(&value.len()) && value.bytes().all(|byte| byte.is_ascii_graphic()))
        .and_then(|value| HeaderValue::from_str(&value).ok())
        .ok_or_else(|| io::Error::other("Set AGENT_UPSTREAM_API_KEY to a printable API key without spaces."))?;
    api_key.set_sensitive(true);
    let token = env::var("AGENT_ACCESS_TOKEN")
        .ok()
        .filter(|value| {
            (32..=256).contains(&value.len())
                && value.bytes().all(|byte| byte.is_ascii_alphanumeric() || b"._~+/-".contains(&byte))
        })
        .ok_or_else(|| io::Error::other("Set AGENT_ACCESS_TOKEN to a 32 to 256 character bearer token."))?;
    Ok(Some((api_key, Arc::from(format!("Bearer {token}")))))
}

fn upstream_origin() -> io::Result<Url> {
    if !SERVER.is_empty() {
        return Url::parse(SERVER).map_err(|_| io::Error::other("Invalid generated read."));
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
