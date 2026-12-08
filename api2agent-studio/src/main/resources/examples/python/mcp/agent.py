import asyncio
import json
import sys

from mcp.server import Server
from mcp.server.stdio import stdio_server
from mcp.types import TextContent, Tool

from support import LIMIT, prepare_request, read_api, resolve_origin, upstream_headers

upstream = resolve_origin(@@SERVER@@)
profile = json.loads(@@REQUEST_TEXT@@)
credential_headers = upstream_headers(upstream, @@KEY_HEADER@@, profile)
server = Server(@@TITLE@@)
tool = Tool(name=@@ID@@, description=@@SUMMARY@@, inputSchema=json.loads(@@SCHEMA_TEXT@@))


@server.list_tools()
async def list_tools():
    return [tool]


@server.call_tool(validate_input=False)
async def call_tool(name, arguments):
    if name != tool.name:
        raise ValueError("Unknown tool.")
    try:
        request = prepare_request(@@PATH@@, @@RULES@@, profile, arguments)
    except ValueError:
        raise ValueError("Invalid tool arguments.") from None
    try:
        result = await asyncio.to_thread(read_api, @@METHOD@@, upstream, request, @@OUTPUTS@@, credential_headers)
        return result if isinstance(result, dict) else [TextContent(type="text", text=json.dumps(result))]
    except Exception:
        raise ValueError("The upstream API did not return an approved response.") from None


async def bounded_input():
    while line := await asyncio.to_thread(sys.stdin.buffer.readline, LIMIT + 1):
        if len(line) > LIMIT:
            return
        try:
            payload = json.loads(line.decode("utf-8"), parse_float=lambda _: None)
            yield json.dumps(payload, allow_nan=False)
        except (ValueError, RecursionError):
            yield ""


async def main():
    async with stdio_server(stdin=bounded_input()) as (reader, writer):
        await server.run(reader, writer, server.create_initialization_options())


if __name__ == "__main__":
    asyncio.run(main())
