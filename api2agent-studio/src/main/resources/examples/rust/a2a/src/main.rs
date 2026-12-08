mod request;
mod support;

use a2a::AgentSkill;
use reqwest::{Client, header};
use serde_json::Value;

use request::{OperationRequest, PreparedRequest};

const SERVER: &str = @@SERVER@@;
const METHOD: &str = @@METHOD@@;
const PATH: &str = @@PATH@@;
const OPERATION: &str = @@ID@@;
const LIMIT: usize = 65536;
const SAFE_INTEGER: u64 = 9007199254740991;
const KEY_HEADER: &str = @@KEY_HEADER@@;

#[tokio::main]
async fn main() -> std::io::Result<()> {
    let skill = AgentSkill {
        id: OPERATION.into(),
        name: @@SUMMARY@@.into(),
        description: format!("{METHOD} {PATH}"),
        tags: vec!["rest".into()],
        examples: None,
        input_modes: None,
        output_modes: None,
        security_requirements: None,
    };
    support::serve(@@TITLE@@, skill).await
}

async fn invoke(client: &Client, operation: &OperationRequest, prepared: PreparedRequest) -> Option<Value> {
    let mut request = client
        .request(operation.method.clone(), prepared.url)
        .headers(operation.headers.clone())
        .header(header::ACCEPT, "application/json");
    if let Some((media, body)) = prepared.body {
        request = request.header(header::CONTENT_TYPE, media).body(body);
    }
    support::project(request.send().await.ok()?).await
}
