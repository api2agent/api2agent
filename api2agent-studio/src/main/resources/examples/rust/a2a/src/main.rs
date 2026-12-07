mod support;

use a2a::AgentSkill;
use reqwest::{Client, Method, header::HeaderValue};
use serde_json::Value;

const SERVER: &str = @@SERVER@@;
const METHOD: &str = @@METHOD@@;
const PATH: &str = @@PATH@@;
const OPERATION: &str = @@ID@@;
const KEY_HEADER: &str = @@KEY_HEADER@@;

#[tokio::main]
async fn main() -> std::io::Result<()> {
    let skill = AgentSkill {
        id: OPERATION.into(),
        name: @@SUMMARY@@.into(),
        description: format!("{METHOD} {PATH}"),
        tags: vec!["rest-read".into()],
        examples: None,
        input_modes: None,
        output_modes: None,
        security_requirements: None,
    };
    support::serve(@@TITLE@@, skill).await
}

async fn invoke(client: &Client, origin: &str, path: &str, api_key: Option<&HeaderValue>) -> Option<Value> {
    let method = match METHOD {
        "GET" => Method::GET,
        "HEAD" => Method::HEAD,
        _ => return None,
    };
    let mut request = client
        .request(method, format!("{origin}{path}"))
        .header("Accept", "application/json");
    if let Some(api_key) = api_key {
        request = request.header(KEY_HEADER, api_key.clone());
    }
    let response = request.send().await.ok()?;
    support::project(response).await
}
