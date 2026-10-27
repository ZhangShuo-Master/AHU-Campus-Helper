"""Package only explicitly allowed source files; never ship credentials or signing keys."""
from pathlib import Path
import hashlib
import shutil
import zipfile
import re

root = Path(__file__).resolve().parent.parent
dist = root / "dist"
dist.mkdir(exist_ok=True)
version = re.search(r"versionName '([^']+)'", (root / "app/build.gradle").read_text(encoding="utf-8")).group(1)
apk = dist / f"AHU-Campus-Helper-{version}.apk"
shutil.copy2(root / "app/build/outputs/apk/release/app-release.apk", apk)
shutil.copy2(root / "README.md", dist / "使用说明.md")
shutil.copy2(root / "docs/VERIFICATION.md", dist / "VERIFICATION.md")

files = [root / name for name in (
    "README.md", ".gitignore", "settings.gradle", "build.gradle", "gradle.properties",
    "gradlew", "gradlew.bat", "app/build.gradle", "tools/build.ps1", "tools/test.ps1",
    "tools/package.py", "tools/capture-preview.ps1",
)]
for directory in ("app/src", "tests", "docs", "gradle/wrapper"):
    files.extend(p for p in (root / directory).rglob("*") if p.is_file())

source = dist / f"AHU-Campus-Helper-{version}-source.zip"
with zipfile.ZipFile(source, "w", zipfile.ZIP_DEFLATED) as archive:
    for path in sorted(set(files)):
        relative = path.relative_to(root)
        if any(part in {".signing", ".research", ".tools", "build"} for part in relative.parts):
            raise RuntimeError("Disallowed file in source archive")
        archive.write(path, "AHU-Campus-Helper/" + relative.as_posix())
with zipfile.ZipFile(source) as archive:
    assert archive.testzip() is None
    assert not any(".jks" in name or "local.properties" in name for name in archive.namelist())

checksums = []
for path in (apk, source):
    digest = hashlib.sha256(path.read_bytes()).hexdigest()
    checksums.append(f"{digest}  {path.name}")
    print(f"{path.name}: {path.stat().st_size} bytes; SHA256 {digest}")
(dist / "SHA256SUMS.txt").write_text("\n".join(checksums) + "\n", encoding="ascii")
print(f"Source archive: {len(files)} files; no signing keys, local config or research downloads.")
