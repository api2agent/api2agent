import argparse
import asyncio
import ipaddress
import json
import os
import shutil
import subprocess
from contextlib import ExitStack
from functools import partial
from pathlib import Path
from tempfile import TemporaryDirectory
from time import monotonic, sleep
from uuid import uuid4

import httpx

from clients import benchmark_mcp, verify_a2a, verify_mcp
from fixture import TRUSTSTORE_PASSWORD, prepare

UPSTREAM_IMAGE = (
    "docker.io/library/python:3.14.10-slim-bookworm"
    "@sha256:59f6892d5620527923071f2ae8c374f90a9208728b70ff6e72e80d75ae2dc8ff"
)
RUNTIME_HEALTH = ["CMD", "java", "-jar", "/opt/api2agent/api2agent.jar", "health", "--port", "8080"]
TRUST_PATH = "/opt/api2agent/fixture-trust.p12"
TRUST_OPTIONS = (
    f"-Djavax.net.ssl.trustStore={TRUST_PATH} -Djavax.net.ssl.trustStoreType=PKCS12 "
    f"-Djavax.net.ssl.trustStorePassword={TRUSTSTORE_PASSWORD}"
)


def engine(binary):
    def call(*arguments, check=True, environment=None):
        env = {**os.environ, **(environment or {})}
        result = subprocess.run([binary, *arguments], text=True, stdout=subprocess.PIPE,
                                stderr=subprocess.PIPE, timeout=180, check=False, env=env)
        if check and result.returncode:
            raise RuntimeError(f"{binary} {arguments[0]} failed ({result.returncode}): "
                               f"{result.stdout.strip()} {result.stderr.strip()}")
        return result
    return call


def inspect(run, resource, kind):
    return json.loads(run(kind, "inspect", resource).stdout)[0]


def wait_until(check, description, seconds=65):
    deadline = monotonic() + seconds
    while monotonic() < deadline:
        result = check()
        if result:
            return result
        sleep(0.25)
    raise AssertionError(f"Timed out waiting for {description}")


def mount(source, target):
    return f"type=bind,source={source},target={target},readonly"


def fixture_peer(network):
    if "subnets" in network:
        subnets = [entry["subnet"] for entry in network["subnets"]]
    else:
        subnets = [entry["Subnet"] for entry in network["IPAM"]["Config"]]
    address_space = next(ipaddress.ip_network(subnet) for subnet in subnets
                         if ipaddress.ip_network(subnet).version == 4)
    return str(address_space.network_address + 10)


def export_package(run, cleanup, name, image, workspace, key):
    run("create", "--name", name, "--network", "none", "--mount", mount(workspace / "inputs", "/inputs"),
        image, "export", "--review", "/inputs/review.json", "--deployment", "/inputs/deployment.json",
        "--output", "/tmp/package")
    cleanup.callback(run, "rm", "--force", name, check=False)
    run("start", "--attach", name)
    package = workspace / "package"
    run("cp", name + ":/tmp/package", str(package))
    assert {file.name for file in package.iterdir()} == {
        "config.json", "policy.json", "operations.json", "openapi-snapshot.json",
        "lock.json", "compose.yaml", "README.md",
    }
    assert all(key.encode() not in file.read_bytes() for file in package.iterdir())
    package.chmod(0o755)
    for file in package.iterdir():
        file.chmod(0o444)
    return package


def app_flags(package, secrets, trustfile, network, expected_resources=()):
    return [
        "--network", network,
        "--read-only",
        "--cap-drop", "ALL",
        "--security-opt", "no-new-privileges",
        "--tmpfs", "/tmp:rw,nosuid,nodev,noexec,size=64m",
        "--mount", mount(package, "/opt/api2agent/package"),
        "--mount", mount(secrets, "/run/secrets"),
        "--mount", mount(trustfile, TRUST_PATH),
        "--env", "JAVA_TOOL_OPTIONS=" + TRUST_OPTIONS,
        *expected_resources,
    ]


def start_runtime(run, cleanup, options, name, package, secrets, trustfile, network, expected_image):
    if options.no_compose:
        flags = app_flags(package, secrets, trustfile, network,
                          ("--memory", "512m", "--cpus", "2", "--pids-limit", "128"))
        run("run", "--detach", "--name", name, "--publish", "127.0.0.1::8080", *flags, options.image)
        cleanup.callback(run, "rm", "--force", name, check=False)
        address = run("port", name, "8080/tcp").stdout.strip()
        return name, f"http://{address}"
    compose_file = package / "compose.yaml"
    override = package.parent / "test-compose.json"
    compose_run = partial(run, environment={"API2AGENT_SECRET_DIR": str(secrets)})
    compose = ("compose", "--project-name", name, "-f", str(compose_file))
    services = json.loads(compose_run(*compose, "config", "--format", "json").stdout)["services"]
    assert list(services) == ["runtime"]
    service = "runtime"
    assert services[service]["image"] == expected_image
    assert services[service]["healthcheck"]["test"] == RUNTIME_HEALTH
    override.write_text(json.dumps({
        "services": {service: {
            "image": options.image,
            "pull_policy": "never",
            "volumes": [f"{trustfile}:{TRUST_PATH}:ro"],
            "environment": {"JAVA_TOOL_OPTIONS": TRUST_OPTIONS},
        }},
        "networks": {"default": {"name": network, "external": True}},
    }), encoding="utf-8")
    compose += ("-f", str(override))
    cleanup.callback(compose_run, *compose, "down", "--timeout", "10", check=False)
    compose_run(*compose, "up", "--detach", "--no-build")
    container = compose_run(*compose, "ps", "--quiet", service).stdout.strip()
    address = compose_run(*compose, "port", service, "8080").stdout.strip()
    assert container and address.startswith("127.0.0.1:")
    return container, f"http://{address}"


def expect_refusal(run, package, secrets, trustfile, network, image, diagnostic):
    outcome = run("run", "--rm", *app_flags(package, secrets, trustfile, network), image, check=False)
    assert 0 < outcome.returncode < 125, "Runtime must fail cleanly before serving"
    assert diagnostic in (outcome.stdout + outcome.stderr).lower(), "Missing safe startup diagnostic"


def test_refusals(run, workspace, package, secrets, trustfile, network, image):
    empty = workspace / "empty"
    empty.mkdir(mode=0o755)
    expect_refusal(run, package, empty, trustfile, network, image, "credentials_unavailable")
    tampered = workspace / "tampered"
    shutil.copytree(package, tampered)
    lock_file = tampered / "operations.json"
    lock_file.chmod(0o644)
    lock_file.write_bytes(lock_file.read_bytes() + b" ")
    expect_refusal(run, tampered, secrets, trustfile, network, image, "package_integrity_failed")


def check_container(run, name, container):
    config = container["HostConfig"]
    assert container["Config"]["User"] == "10001:10001"
    assert config["ReadonlyRootfs"]
    process = dict(line.split(":", 1) for line in run("exec", name, "cat", "/proc/1/status").stdout.splitlines())
    assert int(process["CapEff"].strip(), 16) == 0
    assert int(process["CapBnd"].strip(), 16) == 0
    assert process["NoNewPrivs"].strip() == "1"
    assert any("no-new-privileges" in value for value in config["SecurityOpt"])
    assert config["Memory"] == 512 * 1024**2 and config["PidsLimit"] == 128
    if config.get("NanoCpus"):
        assert config["NanoCpus"] == 2_000_000_000
    else:
        assert config["CpuQuota"] == 2 * config["CpuPeriod"] and config["CpuQuota"] > 0
    mounts = {binding["Destination"]: binding for binding in container["Mounts"]}
    for target in ("/opt/api2agent/package", "/run/secrets", TRUST_PATH):
        assert not mounts[target]["RW"]


def sample_resources(run, container):
    memory = run("exec", container, "cat", "/sys/fs/cgroup/memory.current")
    cpu = run("exec", container, "cat", "/sys/fs/cgroup/cpu.stat")
    cpu_usage = dict(line.split() for line in cpu.stdout.splitlines())["usage_usec"]
    return {"memoryBytes": int(memory.stdout.strip()), "cpuUsageMicroseconds": int(cpu_usage)}


def run_acceptance(options):
    run = engine(options.engine)
    image = inspect(run, options.image, "image")
    assert image["Architecture"] == "amd64" and image["Os"] == "linux"
    assert image["Config"]["User"] == "10001:10001"
    assert image["Config"]["Labels"]["org.opencontainers.image.title"] == "API2Agent"
    health_check = image["Config"].get("Healthcheck") or image.get("Healthcheck")
    if options.no_compose or health_check is not None:
        assert health_check and health_check["Test"] == RUNTIME_HEALTH
    digest = image.get("Digest") or (image.get("Descriptor") or {}).get("digest")
    image_digest = (digest or image["Id"]).removeprefix("sha256:")
    image_reference = f"registry.example/api2agent/runtime@sha256:{image_digest}"
    suffix = uuid4().hex[:12]
    network, upstream, exporter, app = (f"api2agent-{part}-{suffix}" for part in
                                        ("network", "upstream", "export", "runtime"))

    with TemporaryDirectory(prefix="api2agent-deployment-") as directory, ExitStack() as cleanup:
        workspace = Path(directory)
        network_flags = ["--subnet", str(options.subnet)] if options.subnet else []
        run("network", "create", *network_flags, network)
        cleanup.callback(run, "network", "rm", network, check=False)
        peer = fixture_peer(inspect(run, network, "network"))
        signer, key, artifact_digest, trustfile = prepare(workspace, peer, image_reference, options.benchmark)
        package = export_package(run, cleanup, exporter, options.image, workspace, key)
        secrets = workspace / "secrets"
        secrets.mkdir(mode=0o755)
        secret = secrets / "upstream_key"
        secret.write_text(key, encoding="ascii")
        secret.chmod(0o444)
        assert not any(key in path.read_text(encoding="utf-8") for path in package.iterdir() if path.is_file())

        owner = ["--user", f"{os.getuid()}:{os.getgid()}"] if options.fixture_owner else []
        run("run", "--detach", *owner, "--name", upstream, "--network", network, "--ip", peer,
            "--mount", mount(workspace / "upstream", "/fixture"), "--read-only",
            "--cap-drop", "ALL", "--security-opt", "no-new-privileges",
            UPSTREAM_IMAGE, "python", "-B", "/fixture/upstream.py")
        cleanup.callback(run, "rm", "--force", upstream, check=False)

        def upstream_logs():
            return run("logs", upstream).stdout.splitlines()

        wait_until(lambda: "ready" in upstream_logs(), "fixture HTTPS upstream", 15)
        test_refusals(run, workspace, package, secrets, trustfile, network, options.image)
        start = monotonic()
        container, origin = start_runtime(
            run, cleanup, options, app, package, secrets, trustfile, network, image_reference,
        )

        def responding():
            try:
                return httpx.get(origin + "/.well-known/agent-card.json", timeout=1, trust_env=False).status_code == 200
            except httpx.TransportError:
                return False

        wait_until(responding, "the public Agent Card")
        startup = round((monotonic() - start) * 1000, 2)
        details = inspect(run, container, "container")
        check_container(run, container, details)
        mcp = asyncio.run(asyncio.wait_for(verify_mcp(origin, signer, options.samples), timeout=45))
        a2a = asyncio.run(asyncio.wait_for(verify_a2a(origin, signer, options.samples), timeout=45))
        wait_until(lambda: healthy(inspect(run, container, "container")), "image health check")
        benchmark = {}
        expected_calls = 2 * options.samples
        if options.benchmark:
            benchmark = asyncio.run(asyncio.wait_for(
                benchmark_mcp(origin, signer, lambda: sample_resources(run, container)), timeout=180,
            ))
            expected_calls += sum(phase["accepted"]["count"] for phase in benchmark.values())
        calls = [json.loads(line) for line in upstream_logs() if line != "ready"]
        request = {"pathMatched": True, "apiKeyMatched": True, "receivedCallerAuthorization": False}
        assert calls == [request] * expected_calls
        print(json.dumps({"startupMs": startup, "mcp": mcp, "a2a": a2a, "upstreamCalls": len(calls),
                          "artifactSha256": artifact_digest, "imageId": image["Id"],
                          "launcher": "run" if options.no_compose else "compose", **benchmark}))


def healthy(container):
    state = container["State"]
    status = state.get("Health") or state.get("Healthcheck") or {}
    return status.get("Status") == "healthy"


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--engine", choices=["docker", "podman"], default="docker")
    parser.add_argument("--image", required=True)
    parser.add_argument("--fixture-owner", action="store_true")
    parser.add_argument("--subnet", type=ipaddress.IPv4Network)
    parser.add_argument("--no-compose", action="store_true")
    parser.add_argument("--samples", type=int, choices=range(1, 21), default=5)
    parser.add_argument("--benchmark", action="store_true")
    options = parser.parse_args()
    run_acceptance(options)


if __name__ == "__main__":
    main()
