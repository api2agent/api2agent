import asyncio
import json
import sys
from importlib.metadata import version
from pathlib import Path
from urllib.parse import urlsplit
from uuid import uuid4

import httpx
from a2a.client.card_resolver import A2ACardResolver
from a2a.client.client import ClientCallContext
from a2a.client.errors import A2AClientError
from a2a.client.transports.jsonrpc import JsonRpcTransport
from a2a.types.a2a_pb2 import ROLE_AGENT, SendMessageRequest
from a2a.utils.errors import ContentTypeNotSupportedError, ExtensionSupportRequiredError, InvalidParamsError
from google.protobuf.json_format import MessageToDict, ParseDict


def message(extension, product=None):
    part = {"text": "Read p-1"} if product is None else {
        "mediaType": "application/json",
        "data": {"operation": "getProduct", "parameters": {"path": {"id": product}}},
    }
    return {"message": {"messageId": str(uuid4()), "role": "ROLE_USER", "extensions": [extension], "parts": [part]}}


async def refuses(call, exception, match=None):
    try:
        await call
    except exception as error:
        if match is not None:
            assert match in str(error)
        return
    raise AssertionError(f"Expected {exception.__name__}")


async def main(settings):
    endpoint = settings["endpoint"]
    local = urlsplit(endpoint)
    assert local.scheme == "http" and local.hostname == "127.0.0.1" and local.path == "/a2a" and local.port
    origin = f"{local.scheme}://{local.netloc}"
    async with httpx.AsyncClient(follow_redirects=False, trust_env=False, timeout=10) as http:
        card = await A2ACardResolver(http, origin).get_agent_card()
        interface = card.supported_interfaces[0]
        extension = card.capabilities.extensions[0]
        assert interface.url == "https://agent.example/a2a"
        assert interface.protocol_binding == "JSONRPC" and interface.protocol_version == "1.0"
        assert extension.required
        catalog = extension.params["catalogUrl"]
        assert urlsplit(catalog).netloc == urlsplit(interface.url).netloc
        assert urlsplit(catalog).scheme == "https" and urlsplit(catalog).path == "/a2a/catalog"
        headers = {"Authorization": settings["reader"], "A2A-Version": "1.0", "A2A-Extensions": extension.uri}
        catalog_url = origin + urlsplit(catalog).path
        for subject, operation in (("reader", "getProduct"), ("other", "hidden")):
            response = await http.get(catalog_url, headers={**headers, "Authorization": settings[subject]})
            assert response.status_code == 200
            assert [entry["operationId"] for entry in response.json()["operations"]] == [operation]
        denied = await http.get(catalog_url, headers={**headers, "Authorization": settings["wrongAudience"]})
        assert denied.status_code == 401 and "invalid_token" in denied.headers["WWW-Authenticate"]
        transport = JsonRpcTransport(http, card, endpoint, is_shared_httpx=True)
        context = ClientCallContext(service_parameters=headers)

        async def send(product, supplied=context):
            payload = ParseDict(message(extension.uri, product), SendMessageRequest())
            return await transport.send_message(payload, context=supplied)

        without_activation = ClientCallContext(service_parameters={k: v for k, v in headers.items() if k != "A2A-Extensions"})
        await refuses(send("p-1", without_activation), ExtensionSupportRequiredError)
        await refuses(send(None), ContentTypeNotSupportedError)
        await refuses(send(7), InvalidParamsError)
        await refuses(send("p-2"), A2AClientError, "403")
        await refuses(send("rejected"), A2AClientError, "1002")
        expected = (("p-1", {"status": 200, "body": {"id": "p-1", "price": None}}),
                    ("null", {"status": 200, "body": None}), ("empty", {"status": 204}))
        for product, value in expected:
            reply = await send(product)
            assert reply.HasField("message") and reply.message.role == ROLE_AGENT
            assert reply.message.context_id and not reply.message.task_id
            assert list(reply.message.extensions) == [extension.uri]
            assert MessageToDict(reply.message.parts[0].data) == value
        print(json.dumps({"sdk": version("a2a-sdk"), "protocol": interface.protocol_version,
                          "digest": settings["digest"], "results": [value for _, value in expected]}))


asyncio.run(main(json.loads(Path(sys.argv[1]).read_text(encoding="utf-8"))))
