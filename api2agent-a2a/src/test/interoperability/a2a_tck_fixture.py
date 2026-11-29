import json
import os
from pathlib import Path
from urllib.parse import urlsplit

import httpx
import pytest


@pytest.fixture(scope="session", autouse=True)
def route_test_agent():
    fixture = json.loads(Path(os.environ["API2AGENT_A2A_FIXTURE"]).read_text(encoding="utf-8"))
    target = urlsplit(fixture["endpoint"])
    assert target.scheme == "http" and target.hostname == "127.0.0.1" and target.path == "/a2a" and target.port
    canonical = {httpx.URL("https://agent.example/a2a"), httpx.URL("https://agent.example/a2a/")}
    extension = "https://github.com/api2agent/api2agent/blob/main/docs/extensions/structured-invocation/v1.md"
    original_send = httpx.Client.send

    def send(client, request, **kwargs):
        if request.url in canonical:
            request.url = httpx.URL(fixture["endpoint"])
            request.headers["Host"] = target.netloc
            request.headers["Authorization"] = fixture["reader"]
            request.headers.setdefault("A2A-Extensions", extension)
            kwargs["follow_redirects"] = False
        return original_send(client, request, **kwargs)

    with pytest.MonkeyPatch.context() as patch:
        patch.setattr(httpx.Client, "send", send)
        yield
