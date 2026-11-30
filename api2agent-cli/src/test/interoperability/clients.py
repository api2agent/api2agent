import asyncio
import json
import math
import statistics
from importlib.metadata import version
from time import perf_counter
from uuid import uuid4

import httpx
from a2a.client.card_resolver import A2ACardResolver
from a2a.client.client import ClientCallContext
from a2a.client.errors import A2AClientError
from a2a.client.transports.jsonrpc import JsonRpcTransport
from a2a.types.a2a_pb2 import ROLE_AGENT, SendMessageRequest
from google.protobuf.json_format import MessageToDict, ParseDict
from mcp import ClientSession
from mcp.client.streamable_http import streamable_http_client

from fixture import BURST_READER, PUBLIC_ORIGIN, SUSTAINED_READER, token

EXPECTED = {"status": 200, "body": {"id": "p-1"}}


def arguments(product):
    return {"parameters": {"path": {"id": product}}}


def measurements(samples):
    ordered = sorted(samples)
    return {"count": len(ordered), "medianMs": round(statistics.median(ordered) * 1000, 2),
            "p95Ms": round(ordered[math.ceil(0.95 * len(ordered)) - 1] * 1000, 2),
            "maxMs": round(ordered[-1] * 1000, 2)}


async def verify_mcp(origin, signer, samples):
    endpoint = origin + "/mcp"
    audience = PUBLIC_ORIGIN + "/mcp"
    delays = []
    async with httpx.AsyncClient(timeout=5, trust_env=False) as http:
        assert (await http.get(origin + "/studio/")).status_code == 404
        for headers in ({}, {"Authorization": token(signer, PUBLIC_ORIGIN + "/a2a")}):
            refused = await http.post(endpoint, headers=headers)
            assert refused.status_code == 401
        http.headers["Authorization"] = token(signer, audience)
        async with streamable_http_client(endpoint, http_client=http) as (read, write, _):
            async with ClientSession(read, write) as session:
                initialized = await session.initialize()
                assert initialized.protocolVersion == "2025-11-25"
                assert [tool.name for tool in (await session.list_tools()).tools] == ["getProduct"]
                denied = await session.call_tool("getProduct", arguments("p-2"))
                assert denied.isError and denied.content[0].text == "ACCESS_DENIED"
                for _ in range(samples):
                    start = perf_counter()
                    result = await session.call_tool("getProduct", arguments("p-1"))
                    delays.append(perf_counter() - start)
                    assert not result.isError and result.structuredContent == EXPECTED
                    assert json.loads(result.content[0].text) == EXPECTED
    return {"sdk": version("mcp"), "protocol": initialized.protocolVersion, **measurements(delays)}


async def verify_a2a(origin, signer, samples):
    endpoint = origin + "/a2a"
    audience = PUBLIC_ORIGIN + "/a2a"
    delays = []
    async with httpx.AsyncClient(timeout=5, trust_env=False) as http:
        card = await A2ACardResolver(http, origin).get_agent_card()
        interface = card.supported_interfaces[0]
        extension = card.capabilities.extensions[0]
        assert interface.url == audience and interface.protocol_version == "1.0"
        assert interface.protocol_binding == "JSONRPC" and extension.required
        assert extension.params["catalogUrl"] == audience + "/catalog"
        headers = {"Authorization": token(signer, audience), "A2A-Version": "1.0",
                   "A2A-Extensions": extension.uri}
        catalog = await http.get(endpoint + "/catalog", headers=headers)
        assert catalog.status_code == 200
        assert [item["operationId"] for item in catalog.json()["operations"]] == ["getProduct"]
        wrong_audience = {**headers, "Authorization": token(signer, PUBLIC_ORIGIN + "/mcp")}
        refused = await http.get(endpoint + "/catalog", headers=wrong_audience)
        assert refused.status_code == 401
        transport = JsonRpcTransport(http, card, endpoint, is_shared_httpx=True)
        context = ClientCallContext(service_parameters=headers)

        async def send(product):
            payload = {"message": {"role": "ROLE_USER", "messageId": str(uuid4()),
                                   "extensions": [extension.uri], "parts": [{
                "mediaType": "application/json", "data": {"operation": "getProduct", **arguments(product)},
            }]}}
            return await transport.send_message(ParseDict(payload, SendMessageRequest()), context=context)

        try:
            await send("p-2")
        except A2AClientError as denied:
            assert "403" in str(denied)
        else:
            raise AssertionError("A2A accepted the ungranted resource")

        for _ in range(samples):
            start = perf_counter()
            reply = await send("p-1")
            delays.append(perf_counter() - start)
            assert reply.HasField("message") and reply.message.role == ROLE_AGENT
            assert MessageToDict(reply.message.parts[0].data) == EXPECTED
    return {"sdk": version("a2a-sdk"), "protocol": interface.protocol_version, **measurements(delays)}


async def concurrent_reads(origin, signer, subject, batches, width, interval, sample_resources=None):
    endpoint = origin + "/mcp"
    headers = {"Authorization": token(signer, PUBLIC_ORIGIN + "/mcp", subject)}
    accepted, refused, resources = [], [], []

    async with httpx.AsyncClient(headers=headers, timeout=10, trust_env=False) as http:
        async with streamable_http_client(endpoint, http_client=http) as (read, write, _):
            async with ClientSession(read, write) as session:
                await session.initialize()
                await session.list_tools()

                async def invoke():
                    started = perf_counter()
                    reply = await session.call_tool("getProduct", arguments("p-1"))
                    elapsed = perf_counter() - started
                    if reply.isError:
                        assert reply.content[0].text == "RATE_LIMIT_EXCEEDED", reply.content[0].text
                        refused.append(elapsed)
                    else:
                        assert reply.structuredContent == EXPECTED
                        accepted.append(elapsed)

                start = perf_counter()
                for batch in range(batches):
                    await asyncio.sleep(max(0, start + batch * interval - perf_counter()))
                    await asyncio.gather(*(invoke() for _ in range(width)))
                    if sample_resources:
                        resources.append(await asyncio.to_thread(sample_resources))
    return {
        "elapsedSeconds": round(perf_counter() - start, 2),
        "concurrency": width,
        "accepted": measurements(accepted),
        "rateLimited": len(refused),
        "resources": resources,
    }


async def benchmark_mcp(origin, signer, sample_resources):
    sustained = await concurrent_reads(origin, signer, SUSTAINED_READER, 25, 4, 5, sample_resources)
    assert sustained["accepted"]["count"] == 100 and sustained["rateLimited"] == 0
    burst = await concurrent_reads(origin, signer, BURST_READER, 9, 8, 0)
    assert burst["rateLimited"] > 0
    return {"sustained": sustained, "burst": burst}
