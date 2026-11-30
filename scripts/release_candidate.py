import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import secrets
import subprocess
import tarfile
import tempfile
from datetime import datetime, timezone


ROOT = Path(__file__).resolve().parents[1]
JAR = "api2agent-cli/target/api2agent-cli-0.1.0-SNAPSHOT-exec.jar"
ARCHIVE = "api2agent.oci.tar"
SBOM = "api2agent.cdx.json"
PROVENANCE = "provenance.json"
BUNDLE = "provenance.sigstore.json"
MEDIA_TYPE = "application/vnd.oci.image.manifest.v1+json"
TOOLS = {"podman": "5.8.5", "trivy": "0.74.0", "cosign": "3.1.4", "gitleaks": "8.30.1"}
PREDICATE_TYPE = "urn:api2agent:local-candidate-provenance:v1"
SCAN_FINDINGS = 19


def run(*args, cwd=None, env=None, log=None, capture=False, check=True):
    options = {"cwd": cwd or ROOT, "env": env, "encoding": "utf-8", "errors": "replace"}
    if log:
        with log.open("w", encoding="utf-8") as stream:
            result = subprocess.run(args, **options, stdout=stream, stderr=subprocess.STDOUT)
    else:
        result = subprocess.run(args, **options, stdout=subprocess.PIPE if capture else None)
    if check and result.returncode:
        raise ValueError(f"{args[0]} {args[1]} exited with {result.returncode}")
    return result.stdout.strip() if capture else result.returncode


def require_version(tool):
    args = ["version"] if tool in {"cosign", "gitleaks", "trivy"} else ["--version"]
    version = run(tool, *args, capture=True)
    expected = TOOLS[tool]
    if not re.search(r"(?<![\w.])v?" + re.escape(expected) + r"(?![\w.])", version):
        raise ValueError(f"{tool} requires version {expected}")
    return expected


def write_json(path, value):
    path.write_text(json.dumps(value, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")


def read_json(path):
    return json.loads(path.read_bytes())


def file_digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def archive_manifest_digest(path):
    with tarfile.open(path, "r:") as archive:
        members = {}
        for member in archive:
            name = member.name.removeprefix("./")
            if name in members:
                raise ValueError(f"Duplicate OCI archive entry {name}")
            members[name] = member

        def open_member(name):
            member = members.get(name)
            if member is None or not member.isfile():
                raise ValueError(f"Missing OCI archive file {name}")
            return archive.extractfile(member)

        def verify_blob(descriptor, read=False):
            digest = descriptor["digest"]
            if not re.fullmatch(r"sha256:[0-9a-f]{64}", digest):
                raise ValueError("Invalid OCI digest descriptor")
            with open_member("blobs/" + digest.replace(":", "/", 1)) as stream:
                if stream.seek(0, os.SEEK_END) != descriptor["size"]:
                    raise ValueError("Incorrect OCI digest descriptor size")
                stream.seek(0)
                if hashlib.file_digest(stream, "sha256").hexdigest() != digest[7:]:
                    raise ValueError("Incorrect OCI blob digest")
                if read:
                    stream.seek(0)
                    return json.load(stream)

        with open_member("oci-layout") as stream:
            if json.load(stream)["imageLayoutVersion"] != "1.0.0":
                raise ValueError("Unsupported OCI layout version")
        with open_member("index.json") as stream:
            index = json.load(stream)
        manifests = index["manifests"]
        if index["schemaVersion"] != 2 or len(manifests) != 1 or manifests[0]["mediaType"] != MEDIA_TYPE:
            raise ValueError("Expected one OCI image manifest")
        manifest = verify_blob(manifests[0], read=True)
        if manifest["schemaVersion"] != 2 or not manifest["layers"]:
            raise ValueError("Invalid OCI image manifest")
        verify_blob(manifest["config"])
        for layer in manifest["layers"]:
            verify_blob(layer)
        return manifests[0]["digest"]


def scan_status(code):
    return {0: "passed", SCAN_FINDINGS: "findings"}.get(code, "error")


def package_scan_status(code, report, expected_types):
    status = scan_status(code)
    if status == "error" or not report.is_file():
        return "error", {}
    coverage = {}
    for result in read_json(report).get("Results", []):
        package_type = result.get("Type")
        count = len(result.get("Packages") or [])
        if package_type and count:
            coverage[package_type] = coverage.get(package_type, 0) + count
    return (status if expected_types <= coverage.keys() else "error"), coverage


def sign(output, signing_key, public_key, ephemeral):
    with tempfile.TemporaryDirectory(prefix="api2agent-candidate-key-") as directory:
        key_env = os.environ.copy()
        if ephemeral:
            key_env["COSIGN_PASSWORD"] = secrets.token_urlsafe(32)
            run("cosign", "generate-key-pair", cwd=directory, env=key_env)
            signing_key = Path(directory) / "cosign.key"
            public_key = Path(directory) / "cosign.pub"
        shutil.copyfile(public_key, output / "candidate.pub")
        signing_config = Path(directory) / "signing-config.json"
        run("cosign", "signing-config", "create", "--out", str(signing_config))
        run("cosign", "sign-blob", "--yes", "--signing-config", str(signing_config),
            "--key", str(signing_key), "--bundle", str(output / BUNDLE),
            str(output / PROVENANCE), env=key_env)
    return verify(output, public_key=output / "candidate.pub", check_version=False)


def verify(output, public_key, check_version=True):
    if check_version:
        require_version("cosign")
    run("cosign", "verify-blob", "--insecure-ignore-tlog",
        "--key", str(public_key), "--bundle", str(output / BUNDLE), str(output / PROVENANCE))
    statement = read_json(output / PROVENANCE)
    current_digests = expected_subjects(output, archive_manifest_digest(output / ARCHIVE))
    if (statement["_type"] != "https://in-toto.io/Statement/v1"
            or statement["predicateType"] != PREDICATE_TYPE
            or statement["subject"] != current_digests):
        raise ValueError("Signed provenance subjects do not match the archive and SBOM")
    return "passed"


def expected_subjects(output, manifest_digest):
    return [
        {"name": ARCHIVE, "digest": {"sha256": file_digest(output / ARCHIVE)}},
        {"name": "oci-image-manifest", "digest": {"sha256": manifest_digest[7:]}},
        {"name": SBOM, "digest": {"sha256": file_digest(output / SBOM)}},
    ]


def scan_candidate(output, jar, jar_digest, checks, coverage):
    refs = run("git", "for-each-ref", "--format=%(objectname) %(refname)", capture=True)
    (output / "history-refs.txt").write_text(refs + "\n", encoding="utf-8")
    checks["gitHistorySecrets"] = scan_status(run(
        "gitleaks", "git", "--log-opts=HEAD --all --full-history --no-textconv",
        "--redact=100", "--exit-code", str(SCAN_FINDINGS), str(ROOT),
        log=output / "history-secrets.log", check=False))
    trivy = ("trivy", "--timeout", "12m")
    with tempfile.TemporaryDirectory(prefix="api2agent-candidate-scan-") as directory:
        workspace = Path(directory)
        layout = workspace / "image-layout"
        with tarfile.open(output / ARCHIVE, "r:") as archive:
            archive.extractall(layout, filter="data")
        def scan(*args, report, check=True):
            report_path = output / f"{report}.json"
            code = run(*trivy, *args, "--disable-telemetry", "--output", str(report_path),
                       cwd=workspace, log=output / f"{report}.log", check=check)
            if code in {0, SCAN_FINDINGS} and not report_path.is_file():
                return 2
            return code
        scan("image", "--input", layout.name, "--format", "cyclonedx", report="api2agent.cdx")
        if not read_json(output / SBOM).get("components"):
            raise ValueError("Trivy produced an empty SBOM")
        checks["sbom"] = "passed"
        dependencies = workspace / "dependencies"
        dependencies.mkdir()
        sources = workspace / "source-dependencies"
        names = run("git", "ls-files", "--", "pom.xml", ":(glob)**/pom.xml",
                    ":(glob)**/package-lock.json", capture=True).splitlines()
        if not names:
            raise ValueError("No tracked dependency descriptors were found")
        for name in names:
            destination = sources / name
            destination.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(ROOT / name, destination)
        copy = dependencies / jar.name
        shutil.copyfile(jar, copy)
        if file_digest(copy) != jar_digest:
            raise ValueError("Runtime JAR changed while creating the candidate")
        gate = ("--exit-code", str(SCAN_FINDINGS), "--format", "json")
        severity = ("--severity", "HIGH,CRITICAL")

        def vulnerability_scan(name, report, expected_types, *arguments):
            code = scan(*arguments, "--scanners", "vuln", "--list-all-pkgs", *gate, *severity,
                        report=report, check=False)
            checks[name], coverage[name] = package_scan_status(code, output / f"{report}.json", expected_types)

        vulnerability_scan("runtimeDependencies", "dependencies", {"jar"}, "rootfs", dependencies.name)
        vulnerability_scan("sourceDependencies", "source-dependencies", {"pom", "npm"},
                           "fs", "--include-dev-deps", sources.name)
        vulnerability_scan("runtimeImage", "image-scan", {"ubuntu", "jar"}, "image", "--input", layout.name)
        checks["runtimeImageSecrets"] = scan_status(scan(
            "image", "--input", layout.name, "--scanners", "secret", *gate,
            report="image-secrets", check=False))
        checks["imageLicenseInventory"] = scan_status(scan(
            "image", "--input", layout.name, "--scanners", "license", "--format", "json",
            report="image-licenses", check=False))
    return json.loads(run("trivy", "version", "--format", "json", capture=True))


def build(output, signing_key, public_key, ephemeral):
    if output.is_relative_to(ROOT):
        raise ValueError("Choose a new output directory outside the worktree")
    if any(key and key.resolve().is_relative_to(ROOT) for key in (signing_key, public_key)):
        raise ValueError("Keep operator keys outside the worktree")
    if run("git", "status", "--porcelain", capture=True):
        raise ValueError("Candidate source must be a clean committed worktree")
    commit = run("git", "rev-parse", "HEAD", capture=True)
    commit_timestamp = run("git", "show", "-s", "--format=%ct", commit, capture=True)
    versions = {tool: require_version(tool) for tool in TOOLS}
    jar = ROOT / JAR
    if not jar.is_file():
        raise ValueError(f"Build {JAR} with the Maven wrapper before creating the candidate")
    dockerfile = ROOT / "Dockerfile"
    if not dockerfile.is_file():
        raise ValueError("Candidate source is missing the Dockerfile")
    tag = f"localhost/api2agent-candidate:{commit[:12]}"
    archive = output / ARCHIVE
    output.mkdir(mode=0o700, parents=True)
    result = {
        "sourceCommit": commit,
        "recordedAtUtc": datetime.now(timezone.utc).isoformat(),
        "tools": versions,
        "signingMode": "ephemeral-local-only" if ephemeral else "operator-key",
        "publicRelease": "pending maintainer approval",
        "checks": {},
        "packageScanCoverage": {},
    }
    try:
        with tempfile.TemporaryDirectory(prefix="api2agent-candidate-context-") as directory:
            context = Path(directory)
            (context / JAR).parent.mkdir(parents=True)
            for path in ("Dockerfile", JAR):
                shutil.copyfile(ROOT / path, context / path)
            materials = {path: file_digest(context / path) for path in ("Dockerfile", JAR)}
            run("podman", "build", "--platform", "linux/amd64", "--format", "oci",
                "--pull=missing", "--timestamp", commit_timestamp, "--iidfile", str(context / "image-id"),
                "--tag", tag, str(context), log=output / "build.log")
            image_id = (context / "image-id").read_text().strip()
            run("podman", "save", "--format", "oci-archive", "--output", str(archive),
                image_id, log=output / "save.log")
        manifest_digest = archive_manifest_digest(archive)
        result["ociManifestDigest"] = manifest_digest
        result["checks"]["imageArchive"] = "passed"
        result["trivyDatabases"] = scan_candidate(output, jar, materials[JAR], result["checks"], result["packageScanCoverage"])
        write_json(output / PROVENANCE, {
            "_type": "https://in-toto.io/Statement/v1",
            "predicateType": PREDICATE_TYPE,
            "subject": expected_subjects(output, manifest_digest),
            "predicate": {
                "sourceCommit": commit,
                "imageId": image_id,
                "materials": materials,
                "tools": versions,
                "scanChecks": result["checks"].copy(),
                "packageScanCoverage": result["packageScanCoverage"],
                "trivyDatabases": result["trivyDatabases"],
                "platform": "linux/amd64",
                "signingMode": result["signingMode"],
            },
        })
        result["checks"]["signedProvenance"] = sign(output, signing_key, public_key, ephemeral)
        passed = all(status == "passed" for status in result["checks"].values())
        result["localCandidateGate"] = "passed" if passed else "blocked"
        return 0 if passed else 1
    finally:
        result.setdefault("localCandidateGate", "blocked")
        write_json(output / "gate.json", result)
        print(f"Local candidate gate {result['localCandidateGate']}. Review {output / 'gate.json'}.")


def main():
    parser = argparse.ArgumentParser(description="Build or verify a local API2Agent OCI candidate")
    commands = parser.add_subparsers(dest="command", required=True)
    create = commands.add_parser("build")
    create.add_argument("--output", type=Path, required=True)
    signing = create.add_mutually_exclusive_group(required=True)
    signing.add_argument("--ephemeral-key", action="store_true")
    signing.add_argument("--signing-key", type=Path)
    create.add_argument("--public-key", type=Path)
    check = commands.add_parser("verify")
    check.add_argument("--output", type=Path, required=True)
    check.add_argument("--public-key", type=Path, required=True)
    args = parser.parse_args()
    output = args.output.resolve()
    public_key = args.public_key.resolve() if args.public_key else None
    try:
        if args.command == "verify":
            verify(output, public_key)
            print("Verified OCI manifest, archive and SBOM against signed provenance.")
            return 0
        if bool(args.signing_key) != bool(public_key):
            parser.error("--public-key must accompany --signing-key")
        signing_key = args.signing_key.resolve() if args.signing_key else None
        return build(output, signing_key, public_key, args.ephemeral_key)
    except (OSError, ValueError, KeyError, TypeError, tarfile.TarError) as error:
        parser.exit(2, f"Candidate error: {error}\n")


if __name__ == "__main__":
    raise SystemExit(main())
