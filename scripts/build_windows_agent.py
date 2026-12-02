import argparse
import os
from pathlib import Path
import platform
import shutil
import subprocess
import tempfile
import zipfile


def build(destination):
    if os.name != "nt" or platform.machine().lower() not in {"amd64", "x86_64"}:
        raise SystemExit("Build the Windows agent template on Windows x64.")

    jlink = shutil.which("jlink")
    compiler = Path(os.environ["WINDIR"]) / "Microsoft.NET/Framework64/v4.0.30319/csc.exe"
    if not jlink or not compiler.is_file():
        raise SystemExit("Building the template requires OpenJDK 25 and the Windows .NET Framework compiler.")
    version = subprocess.check_output([jlink, "--version"], text=True).strip()
    if version.split(".")[0] != "25":
        raise SystemExit("Use the jlink executable from OpenJDK 25.")

    source = Path(__file__).with_name("WindowsAgentLauncher.cs").resolve()
    destination.mkdir(parents=True, exist_ok=True)
    template = destination / "api2agent-windows-template.exe"
    with tempfile.TemporaryDirectory(prefix="api2agent-template-", dir=destination) as directory:
        work = Path(directory)
        runtime = work / "runtime"
        subprocess.run(
            [jlink, "--add-modules", "java.se,jdk.crypto.ec,jdk.unsupported,jdk.zipfs,jdk.charsets,"
             "jdk.localedata,jdk.security.auth,jdk.management",
             "--strip-debug", "--no-header-files", "--no-man-pages", "--compress", "zip-6",
             "--output", str(runtime)],
            check=True,
        )
        archive = work / "runtime.zip"
        with zipfile.ZipFile(archive, "w", zipfile.ZIP_DEFLATED, compresslevel=3) as bundle:
            for file in sorted(runtime.rglob("*")):
                if file.is_file():
                    bundle.write(file, file.relative_to(runtime).as_posix())
        launcher = work / template.name
        subprocess.run(
            [str(compiler), "/nologo", "/target:winexe", "/platform:x64",
             "/reference:System.IO.Compression.dll", "/reference:System.IO.Compression.FileSystem.dll",
             "/reference:System.Windows.Forms.dll", f"/resource:{archive},api2agent-runtime.zip",
             f"/out:{launcher}", str(source)],
            check=True,
        )
        launcher.replace(template)
    print(template)


if __name__ == "__main__":
    inputs = argparse.ArgumentParser(description="Build the self-contained Windows agent template.")
    inputs.add_argument("directory", type=Path, help="Directory containing the executable CLI")
    build(inputs.parse_args().directory.resolve())
