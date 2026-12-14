mod request;
mod upstream;

use rmcp::{
    ErrorData, RoleServer, ServerHandler, ServiceExt,
    model::{CallToolRequestParams, CallToolResponse, CallToolResult, ContentBlock, Implementation,
        ListToolsResult, PaginatedRequestParams, ServerCapabilities, ServerConfig, Tool},
    service::RequestContext,
    transport::async_rw::AsyncRwTransport,
};
use upstream::Upstream;

const SERVER: &str = @@SERVER@@;
const METHOD: &str = @@METHOD@@;
const PATH: &str = @@PATH@@;
const OPERATION: &str = @@ID@@;
const LIMIT: usize = 65536;
const SAFE_INTEGER: u64 = 9007199254740991;
const KEY_HEADER: &str = @@KEY_HEADER@@;

struct RestServer {
    tool: Tool,
    upstream: Upstream,
}

impl ServerHandler for RestServer {
    fn get_info(&self) -> ServerConfig {
        ServerConfig::new(ServerCapabilities::builder().enable_tools().build())
            .with_server_info(Implementation::new(@@TITLE@@, "1.0.0"))
    }

    async fn list_tools(
        &self, _: Option<PaginatedRequestParams>, _: RequestContext<RoleServer>,
    ) -> Result<ListToolsResult, ErrorData> {
        Ok(ListToolsResult::with_all_items(vec![self.tool.clone()]))
    }

    fn get_tool(&self, name: &str) -> Option<Tool> {
        (name == OPERATION).then(|| self.tool.clone())
    }

    async fn call_tool(
        &self, request: CallToolRequestParams, _: RequestContext<RoleServer>,
    ) -> Result<CallToolResponse, ErrorData> {
        if request.name != OPERATION {
            return Err(ErrorData::invalid_params("Unknown tool.", None));
        }
        let Some(prepared) = self.upstream.prepare(request.arguments.unwrap_or_default(), false) else {
            return Ok(CallToolResult::error(vec![ContentBlock::text("Invalid tool arguments.")]).into());
        };
        let result = match self.upstream.invoke(prepared).await {
            Some(data) if data.is_object() => CallToolResult::structured(data),
            Some(data) => CallToolResult::success(vec![ContentBlock::text(data.to_string())]),
            None => CallToolResult::error(vec![ContentBlock::text("The upstream API did not return an approved response.")]),
        };
        Ok(result.into())
    }
}

#[tokio::main]
async fn main() -> Result<(), Box<dyn std::error::Error>> {
    let (upstream, _) = Upstream::configure(false)?;
    let schema: serde_json::Map<String, serde_json::Value> = serde_json::from_str(@@SCHEMA_TEXT@@)?;
    let tool = Tool::new(OPERATION, format!("{} ({METHOD} {PATH})", @@SUMMARY@@), schema);
    let transport = AsyncRwTransport::new_server(tokio::io::stdin(), tokio::io::stdout())
        .with_max_line_length(LIMIT);
    RestServer { tool, upstream }.serve(transport).await?.waiting().await?;
    Ok(())
}
