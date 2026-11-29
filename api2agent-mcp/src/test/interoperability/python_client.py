import asyncio
import json
import sys
from importlib.metadata import version
from pathlib import Path

import httpx
from mcp import ClientSession, McpError
from mcp.client.streamable_http import streamable_http_client


def arguments(product):
    return {"parameters": {"path": {"id": product}}}


async def main(settings):
    endpoint = settings["endpoint"]
    reader_headers = {"Authorization": settings["reader"]}
    async with httpx.AsyncClient() as http:
        response = await http.post(endpoint)
        assert response.status_code == 401
        assert 'resource_metadata="https://agent.example/.well-known/oauth-protected-resource/mcp"' in response.headers[
            "WWW-Authenticate"
        ]
        metadata = await http.get(endpoint.replace("/mcp", "/.well-known/oauth-protected-resource/mcp"))
        assert metadata.json() == {
            "resource": "https://agent.example/mcp",
            "authorization_servers": ["https://identity.example/realms/products"],
        }
        wrong = await http.post(endpoint, headers={"Authorization": settings["wrongAudience"]})
        assert wrong.status_code == 401 and "invalid_token" in wrong.headers["WWW-Authenticate"]
        await list_for_other_subject(endpoint, settings["other"])

        async with httpx.AsyncClient(headers=reader_headers) as reader_http:
            async with streamable_http_client(endpoint, http_client=reader_http) as (rx, tx, _):
                async with ClientSession(rx, tx) as session:
                    initialized = await session.initialize()
                    assert initialized.protocolVersion == "2025-11-25"
                    assert [tool.name for tool in (await session.list_tools()).tools] == ["getProduct"]
                    try:
                        await session.call_tool("hidden", {"guess": True})
                        raise AssertionError("Hidden tool was callable")
                    except McpError as error:
                        assert error.error.code == -32602
                    for product, code in ((42, "INVALID_ARGUMENTS"), ("p-2", "ACCESS_DENIED"), ("rejected", "UPSTREAM_AUTH_FAILED")):
                        result = await session.call_tool("getProduct", arguments(product))
                        assert result.isError and result.structuredContent is None
                        expected = f"{code} (403)" if product == "rejected" else code
                        assert result.content[0].text == expected
                    expected = (("p-1", {"status": 200, "body": {"id": "p-1", "price": None}}), ("empty", {"status": 204}))
                    for product, payload in expected:
                        result = await session.call_tool("getProduct", arguments(product))
                        assert not result.isError and result.structuredContent == payload
                        assert json.loads(result.content[0].text) == payload
    print(json.dumps({"client": version("mcp"), "protocol": initialized.protocolVersion, "digest": settings["digest"],
                      "projectedResults": [payload for _, payload in expected]}))


async def list_for_other_subject(endpoint, bearer):
    async with httpx.AsyncClient(headers={"Authorization": bearer}) as http:
        async with streamable_http_client(endpoint, http_client=http) as (rx, tx, _):
            async with ClientSession(rx, tx) as session:
                await session.initialize()
                assert [tool.name for tool in (await session.list_tools()).tools] == ["hidden"]


asyncio.run(main(json.loads(Path(sys.argv[1]).read_text(encoding="utf-8"))))
