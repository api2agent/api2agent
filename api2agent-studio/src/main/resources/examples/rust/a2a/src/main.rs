mod request;
mod support;
mod upstream;

use a2a::AgentSkill;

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
