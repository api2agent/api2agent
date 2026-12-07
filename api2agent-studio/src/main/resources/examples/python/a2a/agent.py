from a2a.types import AgentCapabilities, AgentCard, AgentInterface, AgentSkill

from support import read_api, request_path, resolve_origin, upstream_key_headers
from transport import serve

upstream = resolve_origin(@@SERVER@@)
key_header = @@KEY_HEADER@@
key_headers = upstream_key_headers(upstream, key_header)
skill = AgentSkill(id=@@ID@@, name=@@SUMMARY@@, description=@@SUMMARY@@, tags=["rest-read"])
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
    path = request_path(@@PATH@@, @@RULES@@, arguments, allow_strings=True)
    try:
        return read_api(@@METHOD@@, upstream, path, @@OUTPUTS@@, key_headers)
    except Exception:
        raise RuntimeError("The upstream API did not return an approved response.") from None


if __name__ == "__main__":
    serve(card, invoke, bool(key_header))
