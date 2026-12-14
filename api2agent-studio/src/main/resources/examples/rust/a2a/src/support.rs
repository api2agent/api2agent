use crate::{LIMIT, OPERATION, request::PreparedRequest, upstream::{JSON, Upstream, media_type, single_header}};
use a2a::{
    AgentCard, AgentInterface, AgentSkill, Message, Part, PartContent, Role, SendMessageRequest,
    SendMessageResponse,
};
use axum::{
    Json, Router,
    body::to_bytes,
    extract::{Request, State},
    http::{HeaderValue, StatusCode, header},
    middleware::{self, Next},
    response::{IntoResponse, Response},
    routing::{get, post},
};
use serde_json::json;
use std::{hint::black_box, io, sync::Arc, time::Duration};

const ADDRESS: &str = "127.0.0.1:8080";

pub async fn serve(title: &str, skill: AgentSkill) -> io::Result<()> {
    let (upstream, authorization) = Upstream::configure(true)?;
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

async fn send_message(State(upstream): State<Upstream>, request: Request) -> Response {
    let Some(media) = media_type(request.headers()) else {
        return error(StatusCode::UNSUPPORTED_MEDIA_TYPE, "INVALID_ARGUMENT", "Send JSON.");
    };
    if single_header(request.headers(), "a2a-version") != Some("1.0") {
        return error(StatusCode::BAD_REQUEST, "INVALID_ARGUMENT", "Use A2A-Version 1.0.");
    }
    let body = tokio::time::timeout(Duration::from_secs(5), to_bytes(request.into_body(), LIMIT)).await;
    let Some((prepared, context)) = body.ok().and_then(Result::ok).and_then(|bytes| invocation(&bytes, &upstream)) else {
        return error(StatusCode::BAD_REQUEST, "INVALID_ARGUMENT", "Send one user data part with valid arguments.");
    };
    let Some(data) = upstream.invoke(prepared).await else {
        return error(StatusCode::BAD_GATEWAY, "UNAVAILABLE", "The upstream API did not return an approved response.");
    };
    let mut reply = Message::new(Role::Agent, vec![Part::data(data)]);
    reply.context_id = Some(context);
    ([(header::CONTENT_TYPE, media)], Json(SendMessageResponse::Message(reply))).into_response()
}

fn invocation(bytes: &[u8], upstream: &Upstream) -> Option<(PreparedRequest, String)> {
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
    let arguments = data["arguments"].as_object()?.clone();
    let prepared = upstream.prepare(arguments, true)?;
    let context = message.context_id.filter(|id| !id.trim().is_empty()).unwrap_or_else(a2a::new_context_id);
    Some((prepared, context))
}
