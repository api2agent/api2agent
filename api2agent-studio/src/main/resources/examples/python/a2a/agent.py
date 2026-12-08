import json

from a2a.types import AgentCapabilities, AgentCard, AgentInterface, AgentSkill

from support import prepare_request, read_api, resolve_origin, upstream_headers
from transport import serve

upstream = resolve_origin(@@SERVER@@)
profile = json.loads(@@REQUEST_TEXT@@)
credential_headers = upstream_headers(upstream, @@KEY_HEADER@@, profile)
skill = AgentSkill(id=@@ID@@, name=@@SUMMARY@@, description=@@SUMMARY@@, tags=["rest"])
card = AgentCard(
    name=@@TITLE@@,
    description=skill.description,
    version="1.0.0",
    supported_interfaces=[AgentInterface(
        url="http://127.0.0.1:8080", protocol_binding="HTTP+JSON", protocol_version="1.0"
    )],
    capabilities=AgentCapabilities(),
    default_input_modes=["application/json"],
    default_output_modes=["application/json"],
    skills=[skill],
)


def invoke(arguments):
    request = prepare_request(@@PATH@@, @@RULES@@, profile, arguments, allow_strings=True)
    try:
        return read_api(@@METHOD@@, upstream, request, @@OUTPUTS@@, credential_headers)
    except Exception:
        raise RuntimeError("The upstream API did not return an approved response.") from None


if __name__ == "__main__":
    serve(card, invoke, profile.get("callerProtected", False))
