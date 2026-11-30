import hashlib
import io
import json
import tarfile
import tempfile
import unittest
from pathlib import Path

from release_candidate import archive_manifest_digest, package_scan_status, scan_status


class CandidateTests(unittest.TestCase):
    def test_accepts_single_oci_manifest_and_verifies_referenced_blobs(self):
        with tempfile.TemporaryDirectory() as directory:
            archive = Path(directory) / "image.tar"
            digest = self.write_image(archive)
            self.assertEqual(digest, archive_manifest_digest(archive))

    def test_rejects_archive_with_mutated_layer(self):
        with tempfile.TemporaryDirectory() as directory:
            archive = Path(directory) / "image.tar"
            self.write_image(archive, layer_content=b"altered")
            with self.assertRaisesRegex(ValueError, "digest"):
                archive_manifest_digest(archive)

    def test_scan_status_separates_findings_and_operational_errors(self):
        self.assertEqual("passed", scan_status(0))
        self.assertEqual("findings", scan_status(19))
        self.assertEqual("error", scan_status(1))

    def test_package_scan_requires_inventory_for_all_expected_types(self):
        with tempfile.TemporaryDirectory() as directory:
            report = Path(directory) / "scan.json"
            report.write_text('{"Results":[]}', encoding="utf-8")
            self.assertEqual(("error", {}), package_scan_status(0, report, {"jar"}))
            report.write_text('{"Results":[{"Type":"jar","Packages":[{}]}]}', encoding="utf-8")
            self.assertEqual(("passed", {"jar": 1}), package_scan_status(0, report, {"jar"}))
            self.assertEqual(("error", {"jar": 1}), package_scan_status(0, report, {"jar", "ubuntu"}))
            self.assertEqual(("findings", {"jar": 1}), package_scan_status(19, report, {"jar"}))

    @staticmethod
    def write_image(path, layer_content=b"content"):
        def blob(data):
            return {"digest": "sha256:" + hashlib.sha256(data).hexdigest(), "size": len(data)}

        layer = blob(b"content")
        config_bytes = b"{}"
        config = blob(config_bytes)
        manifest_bytes = json.dumps({"schemaVersion": 2, "config": config, "layers": [layer]}).encode()
        manifest = blob(manifest_bytes)
        manifest["mediaType"] = "application/vnd.oci.image.manifest.v1+json"
        files = {
            "oci-layout": b'{"imageLayoutVersion":"1.0.0"}',
            "index.json": json.dumps({"schemaVersion": 2, "manifests": [manifest]}).encode(),
        }
        for descriptor, data in [(layer, layer_content), (config, config_bytes), (manifest, manifest_bytes)]:
            files["blobs/" + descriptor["digest"].replace(":", "/", 1)] = data
        with tarfile.open(path, "w") as archive:
            for name, data in files.items():
                info = tarfile.TarInfo(name)
                info.size = len(data)
                archive.addfile(info, io.BytesIO(data))
        return manifest["digest"]


if __name__ == "__main__":
    unittest.main()
