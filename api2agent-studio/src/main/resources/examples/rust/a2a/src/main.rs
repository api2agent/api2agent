mod support;

use a2a::AgentSkill;
use reqwest::{Client, Method};
use serde_json::Value;

const SERVER: &str = @@SERVER@@;
const METHOD: &str = @@METHOD@@;
const PATH: &str = @@PATH@@;
const OPERATION: &str = @@ID@@;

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

async fn invoke(client: &Client, origin: &str, path: &str) -> Option<Value> {
    let method = match METHOD {
        "GET" => Method::GET,
        "HEAD" => Method::HEAD,
        _ => return None,
    };
    let response = client
        .request(method, format!("{origin}{path}"))
        .header("Accept", "application/json")
        .send()
        .await
        .ok()?;
    support::project(response).await
}
