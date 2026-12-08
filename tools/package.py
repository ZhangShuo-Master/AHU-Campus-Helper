"""Package verified release deliverables and deterministic source archive.

Official release mode verifies a single staged APK snapshot (identity, release variant,
pinned signing certificate, v2 signature, zipalign) and the bound current-APK line in
docs/VERIFICATION.md, builds and verifies a deterministic source archive matching
SOURCE_MANIFEST (and git ls-files when inside a Git repository), and commits the five
deliverables to dist/ through a cross-process recoverable transaction journal under an
exclusive OS lock.
"""
from __future__ import annotations

import argparse
import ctypes
import hashlib
import json
import os
import re
import shutil
import struct
import subprocess
import sys
import tempfile
import time
import uuid
import zipfile
from pathlib import Path
from typing import Callable, Dict, List, Optional, Sequence, Tuple

EXPECTED_RELEASE_CERT_SHA256 = (
    "e1f6ac98c9e234581a61370963e16bae977c70921e1744ef17b9b7d6c13c14eb"
)
ZIP_PREFIX = "AHU-Campus-Helper/"
ZIP_FIXED_DATE_TIME = (2026, 1, 1, 0, 0, 0)
EXECUTABLE_FILES = frozenset({"gradlew"})
EXPLICIT_STALE_FILES = frozenset({"注意事项.txt"})

SOURCE_MANIFEST: Tuple[str, ...] = (
    ".gitignore",
    "AGENTS.md",
    "README.md",
    "app/build.gradle",
    "app/src/debug/AndroidManifest.xml",
    "app/src/debug/java/com/ahu/portalhelper/PreviewCapture.java",
    "app/src/main/AndroidManifest.xml",
    "app/src/main/java/com/ahu/portalhelper/ConnectionAttempt.java",
    "app/src/main/java/com/ahu/portalhelper/ConnectionSettings.java",
    "app/src/main/java/com/ahu/portalhelper/LocalStore.java",
    "app/src/main/java/com/ahu/portalhelper/MainActivity.java",
    "app/src/main/java/com/ahu/portalhelper/NetworkProfile.java",
    "app/src/main/java/com/ahu/portalhelper/PortalClient.java",
    "app/src/main/java/com/ahu/portalhelper/PortalProtocol.java",
    "app/src/main/java/com/ahu/portalhelper/SignalView.java",
    "app/src/main/java/com/ahu/portalhelper/UiIcon.java",
    "app/src/main/java/com/ahu/portalhelper/WifiConnector.java",
    "app/src/main/java/com/ahu/portalhelper/WifiScanner.java",
    "app/src/main/res/drawable/ic_campus.xml",
    "app/src/main/res/values/strings.xml",
    "app/src/main/res/values/styles.xml",
    "app/src/main/res/xml/backup_rules.xml",
    "app/src/main/res/xml/data_extraction_rules.xml",
    "app/src/main/res/xml/network_security_config.xml",
    "build.gradle",
    "docs/ARCHITECTURE.md",
    "docs/VERIFICATION.md",
    "docs/auto-wifi.md",
    "docs/portal-protocol.md",
    "gradle.properties",
    "gradle/wrapper/gradle-wrapper.jar",
    "gradle/wrapper/gradle-wrapper.properties",
    "gradlew",
    "gradlew.bat",
    "settings.gradle",
    "tests/ConnectionAttemptTest.java",
    "tests/NetworkProfileTest.java",
    "tests/PortalProtocolTest.java",
    "tools/build.ps1",
    "tools/capture-preview.ps1",
    "tools/package.py",
    "tools/test.ps1",
    "tools/test_package.py",
)

SOURCE_SCAN_DIRS: Tuple[str, ...] = ("app/src", "tests", "docs", "gradle/wrapper")

DISALLOWED_DIR_NAMES = frozenset(
    {
        ".git",
        ".gradle",
        ".signing",
        ".research",
        ".tools",
        ".workbuddy",
        "build",
        "dist",
        ".idea",
        "__pycache__",
    }
)
DISALLOWED_FILE_NAMES = frozenset(
    {
        "local.properties",
        "release.properties",
        ".ds_store",
    }
)
DISALLOWED_EXTENSIONS = frozenset(
    {
        ".jks",
        ".keystore",
        ".p12",
        ".pfx",
        ".pem",
        ".key",
        ".iml",
        ".apk",
        ".zip",
        ".pyc",
        ".pyo",
    }
)
PROTECTED_REPO_SUBDIRS = frozenset(
    {
        ".git",
        ".gradle",
        ".signing",
        ".tools",
        "app",
        "docs",
        "gradle",
        "tests",
        "tools",
    }
)

SEMVER_RE = re.compile(r"^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$", re.ASCII)
ARTIFACT_NAME_RE = re.compile(
    r"^AHU-Campus-Helper-(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)(\.apk|-source\.zip)$",
    re.ASCII,
)
SAFE_APK_FILENAME_RE = re.compile(r"^[A-Za-z0-9._-]+\.apk$", re.ASCII)
SAFE_ASCII_NAME_RE = re.compile(r"^[A-Za-z0-9._-]+$", re.ASCII)
HEX64_RE = re.compile(r"^[0-9a-f]{64}$", re.ASCII)
HEX32_RE = re.compile(r"^[0-9a-f]{32}$", re.ASCII)
ORPHAN_PRE_JOURNAL_DIR_RE = re.compile(r"^(?:prep|stage|backup)-[0-9a-f]{32}$", re.ASCII)
ORPHAN_STAGE_PREP_DIR_RE = re.compile(r"^(?:prep|stage)-[0-9a-f]{32}$", re.ASCII)
ORPHAN_JOURNAL_TMP_RE = re.compile(r"^\.journal\.json\.[0-9a-f]{32}\.tmp$", re.ASCII)
META_INF_SIG_RE = re.compile(r"^META-INF/[^/]+\.(SF|RSA|DSA|EC)$", re.IGNORECASE)
VERIFICATION_CURRENT_APK_PREFIX_RE = re.compile(r"^\s*[-*]\s*当前发布\s*APK\s*[：:]")
VERIFICATION_CURRENT_APK_RE = re.compile(
    r"^\s*-\s*当前发布 APK：`([^`]+)`，大小\s*\*\*`([0-9,]+)`\s*字节\*\*（`([0-9]+)`\s*bytes），"
    r"SHA-256：\*\*`([0-9a-f]{64})`\*\*。\s*$"
)
UNSIGNED_ALLOWED_ERROR_LINES = frozenset(
    {
        "ERROR: Missing META-INF/MANIFEST.MF",
        "ERROR: No JAR signatures",
    }
)

FILE_ATTRIBUTE_REPARSE_POINT = 0x0400
INVALID_FILE_ATTRIBUTES = 0xFFFFFFFF


class PackageError(RuntimeError):
    """Raised when any packaging, verification, or recovery invariant fails."""


def _is_reparse_or_symlink(path: Path) -> bool:
    if os.path.islink(path):
        return True
    if os.name == "nt":
        attrs = ctypes.windll.kernel32.GetFileAttributesW(str(path))
        if attrs != INVALID_FILE_ATTRIBUTES and (attrs & FILE_ATTRIBUTE_REPARSE_POINT) != 0:
            return True
    return False


def _assert_no_reparse_chain(base: Path, target: Path) -> None:
    if _is_reparse_or_symlink(base):
        raise PackageError(f"Refusing reparse point or symlink at base path: {base}")
    rel = target.relative_to(base)
    current = base
    for part in rel.parts:
        current = current / part
        if os.path.lexists(current) and _is_reparse_or_symlink(current):
            raise PackageError(f"Refusing reparse point or symlink: {current}")


def _assert_no_reparse_ancestors(target: Path) -> None:
    resolved_parts: List[Path] = []
    cur = target
    while True:
        resolved_parts.append(cur)
        parent = cur.parent
        if parent == cur:
            break
        cur = parent
    for candidate in reversed(resolved_parts):
        if os.path.lexists(candidate) and _is_reparse_or_symlink(candidate):
            raise PackageError(f"Refusing reparse point or symlink in path: {candidate}")


def _is_valid_bare_filename(name: object) -> bool:
    if not isinstance(name, str) or not name:
        return False
    if name in (".", ".."):
        return False
    if "/" in name or "\\" in name or ":" in name or "\x00" in name:
        return False
    return True


def _sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as fh:
        while True:
            chunk = fh.read(65536)
            if not chunk:
                break
            h.update(chunk)
    return h.hexdigest()


def _atomic_write_bytes(
    dest: Path,
    data: bytes,
    *,
    tmp_prefix: Optional[str] = None,
    before_replace: Optional[Callable[[Path, Path], None]] = None,
) -> None:
    prefix = tmp_prefix if tmp_prefix is not None else f".{dest.name}."
    tmp = dest.parent / f"{prefix}{uuid.uuid4().hex}.tmp"
    try:
        with tmp.open("wb") as fh:
            fh.write(data)
            fh.flush()
            os.fsync(fh.fileno())
        if before_replace is not None:
            before_replace(tmp, dest)
        os.replace(tmp, dest)
    finally:
        if os.path.lexists(tmp):
            try:
                tmp.unlink()
            except OSError:
                pass


def _atomic_copy_file(
    src: Path,
    dest: Path,
    *,
    tmp_prefix: Optional[str] = None,
    before_replace: Optional[Callable[[Path, Path], None]] = None,
) -> None:
    prefix = tmp_prefix if tmp_prefix is not None else f".{dest.name}."
    tmp = dest.parent / f"{prefix}{uuid.uuid4().hex}.tmp"
    try:
        with src.open("rb") as rfh, tmp.open("wb") as wfh:
            shutil.copyfileobj(rfh, wfh, 65536)
            wfh.flush()
            os.fsync(wfh.fileno())
        if before_replace is not None:
            before_replace(tmp, dest)
        os.replace(tmp, dest)
    finally:
        if os.path.lexists(tmp):
            try:
                tmp.unlink()
            except OSError:
                pass


def _copy_file_verified(src: Path, dest: Path, *, tmp_prefix: Optional[str] = None) -> str:
    _atomic_copy_file(src, dest, tmp_prefix=tmp_prefix)
    return _sha256_file(dest)


def _norm_win_path(path: Path) -> str:
    return os.path.normcase(os.path.realpath(path))


def _paths_overlap(a: Path, b: Path) -> bool:
    na = Path(_norm_win_path(a))
    nb = Path(_norm_win_path(b))
    if na == nb:
        return True
    return na in nb.parents or nb in na.parents


class RepoLock:
    """Exclusive OS-level non-blocking lock on stable .gradle/package-tx/package.lock."""

    def __init__(self, tx_dir: Path) -> None:
        self.tx_dir = tx_dir
        self.lock_path = tx_dir / "package.lock"
        self._fh = None

    def __enter__(self) -> "RepoLock":
        _assert_no_reparse_ancestors(self.lock_path)
        for parent in (self.tx_dir.parent, self.tx_dir):
            if os.path.lexists(parent) and not parent.is_dir():
                raise PackageError(f"Transaction ancestor is not a directory: {parent}")
        self.tx_dir.mkdir(parents=True, exist_ok=True)
        _assert_no_reparse_ancestors(self.lock_path)
        if os.path.lexists(self.lock_path) and not self.lock_path.is_file():
            raise PackageError(f"Lock path is not a regular file: {self.lock_path}")
        if not os.path.lexists(self.lock_path):
            with self.lock_path.open("a+b") as init_fh:
                init_fh.seek(0, os.SEEK_END)
                if init_fh.tell() == 0:
                    init_fh.write(b"\x00")
                    init_fh.flush()
        fh = self.lock_path.open("r+b")
        try:
            fh.seek(0, os.SEEK_END)
            if fh.tell() == 0:
                fh.write(b"\x00")
                fh.flush()
            fh.seek(0)
            if os.name == "nt":
                import msvcrt

                try:
                    msvcrt.locking(fh.fileno(), msvcrt.LK_NBLCK, 1)
                except OSError as exc:
                    raise PackageError(
                        f"Another packaging process already holds {self.lock_path}"
                    ) from exc
            else:
                import fcntl

                try:
                    fcntl.flock(fh.fileno(), fcntl.LOCK_EX | fcntl.LOCK_NB)
                except OSError as exc:
                    raise PackageError(
                        f"Another packaging process already holds {self.lock_path}"
                    ) from exc
            fh.seek(1)
            meta = f"pid={os.getpid()} ts={int(time.time())}\n".encode("ascii")
            fh.write(meta)
            fh.flush()
            self._fh = fh
            return self
        except Exception:
            fh.close()
            raise

    def __exit__(self, exc_type, exc, tb) -> None:
        fh = self._fh
        self._fh = None
        if fh is None:
            return
        try:
            fh.seek(0)
            if os.name == "nt":
                import msvcrt

                msvcrt.locking(fh.fileno(), msvcrt.LK_UNLCK, 1)
            else:
                import fcntl

                fcntl.flock(fh.fileno(), fcntl.LOCK_UN)
        finally:
            fh.close()


def _parse_gradle_config(build_gradle: Path) -> Dict[str, str]:
    if not build_gradle.is_file() or _is_reparse_or_symlink(build_gradle):
        raise PackageError(f"Missing or invalid app/build.gradle: {build_gradle}")
    text = build_gradle.read_text(encoding="utf-8")
    app_id_m = re.search(r"applicationId\s+'([^']+)'", text)
    ver_name_m = re.search(r"versionName\s+'([^']+)'", text)
    ver_code_m = re.search(r"versionCode\s+([0-9]+)", text)
    bt_ver_m = re.search(r"buildToolsVersion\s+'([^']+)'", text)
    if not (app_id_m and ver_name_m and ver_code_m and bt_ver_m):
        raise PackageError(
            "Failed to parse applicationId/versionName/versionCode/buildToolsVersion from app/build.gradle"
        )
    version_name = ver_name_m.group(1)
    if not SEMVER_RE.match(version_name):
        raise PackageError(f"Non-canonical versionName in app/build.gradle: {version_name!r}")
    return {
        "applicationId": app_id_m.group(1),
        "versionName": version_name,
        "versionCode": ver_code_m.group(1),
        "buildToolsVersion": bt_ver_m.group(1),
    }


def _resolve_sdk_root(real_root: Path) -> Path:
    candidates: List[Path] = []
    tc_env = os.environ.get("CAMPUS_TOOLCHAIN_ROOT")
    if tc_env:
        candidates.append(Path(tc_env) / ".tools" / "android-sdk")
    candidates.append(real_root / ".tools" / "android-sdk")
    for env_key in ("ANDROID_SDK_ROOT", "ANDROID_HOME"):
        val = os.environ.get(env_key)
        if val:
            candidates.append(Path(val))
    local_props = real_root / "local.properties"
    if local_props.is_file() and not _is_reparse_or_symlink(local_props):
        for line in local_props.read_text(encoding="utf-8", errors="ignore").splitlines():
            line = line.strip()
            if line.startswith("sdk.dir="):
                raw = line.split("=", 1)[1].strip().replace("\\:", ":").replace("\\\\", "\\")
                if raw:
                    candidates.append(Path(raw))
    for cand in candidates:
        if cand.is_dir():
            return Path(os.path.realpath(cand))
    raise PackageError("Android SDK not found via CAMPUS_TOOLCHAIN_ROOT/.tools/ANDROID_HOME/local.properties")


def _resolve_jdk_home(real_root: Path) -> Optional[Path]:
    candidates: List[Path] = []
    tc_env = os.environ.get("CAMPUS_TOOLCHAIN_ROOT")
    if tc_env:
        candidates.append(Path(tc_env) / ".tools" / "jdk")
    candidates.append(real_root / ".tools" / "jdk")
    java_home = os.environ.get("JAVA_HOME")
    if java_home:
        candidates.append(Path(java_home))
    java_exe = "java.exe" if os.name == "nt" else "java"
    for cand in candidates:
        if (cand / "bin" / java_exe).is_file():
            return Path(os.path.realpath(cand))
    which_java = shutil.which("java")
    if which_java:
        return Path(os.path.realpath(which_java)).parent.parent
    return None


def _resolve_build_tools(real_root: Path, build_tools_version: str) -> Tuple[Dict[str, Path], Dict[str, str]]:
    sdk_root = _resolve_sdk_root(real_root)
    bt_dir = sdk_root / "build-tools" / build_tools_version
    if not bt_dir.is_dir():
        raise PackageError(f"Required Android Build Tools {build_tools_version} not found at {bt_dir}")
    if os.name == "nt":
        tools = {
            "aapt2": bt_dir / "aapt2.exe",
            "apksigner": bt_dir / "apksigner.bat",
            "zipalign": bt_dir / "zipalign.exe",
        }
    else:
        tools = {
            "aapt2": bt_dir / "aapt2",
            "apksigner": bt_dir / "apksigner",
            "zipalign": bt_dir / "zipalign",
        }
    for name, path in tools.items():
        if not path.is_file():
            raise PackageError(f"Missing build tool {name} at {path}")
    jdk_home = _resolve_jdk_home(real_root)
    if jdk_home is None:
        raise PackageError("JDK not found for apksigner execution")
    env = os.environ.copy()
    env["JAVA_HOME"] = str(jdk_home)
    env["PATH"] = str(jdk_home / "bin") + os.pathsep + env.get("PATH", "")
    return tools, env


def _run_tool(cmd: Sequence[str], env: Dict[str, str]) -> subprocess.CompletedProcess:
    return subprocess.run(
        list(cmd),
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        env=env,
    )


def _validate_and_snapshot_apk(
    real_root: Path,
    cfg: Dict[str, str],
    stage_dir: Path,
    unsigned_mode: bool,
    tools: Dict[str, Path],
    tool_env: Dict[str, str],
) -> Tuple[Path, str, int, str]:
    release_dir = real_root / "app" / "build" / "outputs" / "apk" / "release"
    if not release_dir.is_dir():
        raise PackageError(f"Missing release APK output directory: {release_dir}")
    _assert_no_reparse_chain(real_root, release_dir)

    meta_src = release_dir / "output-metadata.json"
    if not meta_src.is_file() or _is_reparse_or_symlink(meta_src):
        raise PackageError(f"Missing or invalid release output-metadata.json: {meta_src}")

    staged_meta = stage_dir / "output-metadata.json"
    _atomic_copy_file(meta_src, staged_meta)
    try:
        meta = json.loads(staged_meta.read_text(encoding="utf-8"))
    except Exception as exc:
        raise PackageError(f"Invalid JSON in output-metadata.json: {exc}") from exc

    if not isinstance(meta, dict):
        raise PackageError("output-metadata.json root must be a JSON object")
    if meta.get("variantName") != "release":
        raise PackageError(f"Unexpected variantName in output-metadata.json: {meta.get('variantName')!r}")
    if meta.get("applicationId") != cfg["applicationId"]:
        raise PackageError(
            f"applicationId mismatch in output-metadata.json: {meta.get('applicationId')!r} != {cfg['applicationId']!r}"
        )
    elements = meta.get("elements")
    if not isinstance(elements, list) or len(elements) != 1 or not isinstance(elements[0], dict):
        raise PackageError("output-metadata.json must contain exactly 1 release APK element")
    elem = elements[0]
    if str(elem.get("versionCode")) != cfg["versionCode"]:
        raise PackageError(
            f"versionCode mismatch in output-metadata.json: {elem.get('versionCode')!r} != {cfg['versionCode']!r}"
        )
    if elem.get("versionName") != cfg["versionName"]:
        raise PackageError(
            f"versionName mismatch in output-metadata.json: {elem.get('versionName')!r} != {cfg['versionName']!r}"
        )
    output_file = elem.get("outputFile")
    if not isinstance(output_file, str) or not SAFE_APK_FILENAME_RE.match(output_file):
        raise PackageError(f"Invalid or unsafe outputFile in output-metadata.json: {output_file!r}")
    if "/" in output_file or "\\" in output_file or ":" in output_file or ".." in output_file:
        raise PackageError(f"Path components disallowed in outputFile: {output_file!r}")
    allowed_names = {"app-release-unsigned.apk", "app-release.apk"} if unsigned_mode else {"app-release.apk"}
    if output_file not in allowed_names:
        raise PackageError(f"Unexpected outputFile {output_file!r}; expected one of {sorted(allowed_names)}")

    actual_release_entries = set(os.listdir(release_dir))
    if output_file not in actual_release_entries:
        raise PackageError(f"outputFile {output_file!r} not found with exact filename in {release_dir}")
    apk_src = release_dir / output_file
    if not apk_src.is_file() or _is_reparse_or_symlink(apk_src):
        raise PackageError(f"Missing or invalid APK file: {apk_src}")
    if Path(os.path.realpath(apk_src)).parent != Path(os.path.realpath(release_dir)):
        raise PackageError(f"APK resolves outside release output directory: {apk_src}")

    version = cfg["versionName"]
    target_apk_name = (
        f"AHU-Campus-Helper-{version}-unsigned.apk"
        if unsigned_mode
        else f"AHU-Campus-Helper-{version}.apk"
    )
    staged_apk = stage_dir / target_apk_name
    staged_apk_sha256 = _copy_file_verified(apk_src, staged_apk)
    staged_apk_size = staged_apk.stat().st_size

    badging = _run_tool([str(tools["aapt2"]), "dump", "badging", str(staged_apk)], tool_env)
    if badging.returncode != 0:
        raise PackageError(f"aapt2 dump badging failed: {badging.stderr or badging.stdout}")
    pkg_line = None
    for line in badging.stdout.splitlines():
        if line.startswith("package:"):
            pkg_line = line
            break
    if pkg_line is None:
        raise PackageError("aapt2 dump badging did not emit package line")
    for tok in (
        f"name='{cfg['applicationId']}'",
        f"versionCode='{cfg['versionCode']}'",
        f"versionName='{cfg['versionName']}'",
    ):
        if tok not in pkg_line:
            raise PackageError(f"APK badging mismatch ({tok} missing): {pkg_line}")
    if "application-debuggable" in badging.stdout:
        raise PackageError("Refusing debuggable APK for release packaging")

    align = _run_tool([str(tools["zipalign"]), "-c", "-v", "4", str(staged_apk)], tool_env)
    if align.returncode != 0:
        raise PackageError(f"zipalign verification failed: {align.stderr or align.stdout}")

    if unsigned_mode:
        _verify_truly_unsigned_apk(staged_apk, tools["apksigner"], tool_env)
    else:
        _verify_signed_release_apk(staged_apk, tools["apksigner"], tool_env)

    return staged_apk, target_apk_name, staged_apk_size, staged_apk_sha256


def _verify_signed_release_apk(staged_apk: Path, apksigner: Path, tool_env: Dict[str, str]) -> None:
    res = _run_tool([str(apksigner), "verify", "--verbose", "--print-certs", str(staged_apk)], tool_env)
    combined = (res.stdout or "") + "\n" + (res.stderr or "")
    if res.returncode != 0:
        raise PackageError(f"apksigner verification failed:\n{combined.strip()}")
    if "Verified using v2 scheme (APK Signature Scheme v2): true" not in combined:
        raise PackageError("APK is not verified with APK Signature Scheme v2")
    signers_m = re.search(r"Number of signers:\s*(\d+)", combined)
    if not signers_m or int(signers_m.group(1)) != 1:
        raise PackageError(f"Expected exactly 1 APK signer; got output:\n{combined.strip()}")
    cert_m = re.search(r"Signer #1 certificate SHA-256 digest:\s*([0-9a-fA-F]{64})", combined)
    if not cert_m:
        raise PackageError("Could not parse Signer #1 certificate SHA-256 digest from apksigner")
    actual_cert = cert_m.group(1).lower()
    if actual_cert != EXPECTED_RELEASE_CERT_SHA256:
        raise PackageError(
            f"APK certificate SHA-256 {actual_cert} does not match pinned release certificate "
            f"{EXPECTED_RELEASE_CERT_SHA256}"
        )


def _verify_zip_has_no_signing_block_gap(apk_path: Path) -> None:
    raw = apk_path.read_bytes()
    eocd_min = max(0, len(raw) - 22 - 65535)
    eocd_pos = raw.rfind(b"PK\x05\x06", eocd_min)
    if eocd_pos < 0 or eocd_pos + 22 > len(raw):
        raise PackageError("Unsigned APK candidate has invalid ZIP End of Central Directory")
    comment_len = struct.unpack_from("<H", raw, eocd_pos + 20)[0]
    if eocd_pos + 22 + comment_len != len(raw):
        raise PackageError("Unsigned APK candidate contains unexpected trailing bytes after EOCD")
    cd_size, cd_offset = struct.unpack_from("<II", raw, eocd_pos + 12)
    if cd_offset + cd_size != eocd_pos:
        raise PackageError("Unsigned APK candidate has inconsistent Central Directory layout")

    max_local_end = 0
    with zipfile.ZipFile(apk_path, "r") as zf:
        if zf.testzip() is not None:
            raise PackageError("Unsigned APK candidate failed ZIP CRC check")
        for info in zf.infolist():
            if META_INF_SIG_RE.match(info.filename):
                raise PackageError(f"Unsigned mode rejected APK containing v1 signature entry: {info.filename}")
            off = info.header_offset
            if off < 0 or off + 30 > len(raw):
                raise PackageError(f"Corrupt ZIP local header offset in {info.filename}")
            sig, _ver, flags, _method, _mt, _md, _crc, _cs, _us, fnlen, exlen = struct.unpack_from(
                "<IHHHHHIIIHH", raw, off
            )
            if sig != 0x04034B50:
                raise PackageError(f"Corrupt ZIP local header signature in {info.filename}")
            end = off + 30 + fnlen + exlen + info.compress_size
            if flags & 0x08:
                end += 16 if raw[end : end + 4] == b"PK\x07\x08" else 12
            if end > max_local_end:
                max_local_end = end

    if max_local_end != cd_offset:
        raise PackageError(
            f"Unsigned APK candidate contains unexpected {cd_offset - max_local_end}-byte gap "
            f"before Central Directory (possible APK Signing Block or malformed signature structure)"
        )


def _verify_truly_unsigned_apk(staged_apk: Path, apksigner: Path, tool_env: Dict[str, str]) -> None:
    _verify_zip_has_no_signing_block_gap(staged_apk)
    res = _run_tool([str(apksigner), "verify", "--verbose", str(staged_apk)], tool_env)
    combined = ((res.stdout or "") + "\n" + (res.stderr or "")).strip()
    if res.returncode == 0:
        raise PackageError("Unsigned mode rejected an already-signed APK")
    lines = [line.strip() for line in combined.splitlines() if line.strip()]
    error_lines = [line for line in lines if line.startswith("ERROR:")]
    if "DOES NOT VERIFY" not in lines or not error_lines:
        raise PackageError(f"apksigner did not emit expected unsigned diagnostic:\n{combined}")
    unexpected = [line for line in error_lines if line not in UNSIGNED_ALLOWED_ERROR_LINES]
    if unexpected:
        raise PackageError(
            f"Unsigned mode rejected APK with non-unsigned verification errors {unexpected}:\n{combined}"
        )


def _validate_rel_source_path(rel: str) -> None:
    if not rel or rel.startswith("/") or "\\" in rel:
        raise PackageError(f"Invalid relative source path: {rel!r}")
    parts = rel.split("/")
    for part in parts:
        if part in ("", ".", ".."):
            raise PackageError(f"Unsafe relative source path component in {rel!r}")
    for dir_part in parts[:-1]:
        if dir_part.lower() in DISALLOWED_DIR_NAMES:
            raise PackageError(f"Disallowed directory component {dir_part!r} in {rel!r}")
    filename = parts[-1]
    lower_name = filename.lower()
    if lower_name in DISALLOWED_DIR_NAMES or lower_name in DISALLOWED_FILE_NAMES:
        raise PackageError(f"Disallowed file name in source archive: {rel!r}")
    for ext in DISALLOWED_EXTENSIONS:
        if lower_name.endswith(ext):
            raise PackageError(f"Disallowed file extension {ext!r} in source archive: {rel!r}")


def _verify_exact_disk_case(real_root: Path, rel: str) -> Path:
    cur = real_root
    for part in rel.split("/"):
        if _is_reparse_or_symlink(cur):
            raise PackageError(f"Refusing reparse point in source path: {cur}")
        entries = os.listdir(cur)
        if part not in entries:
            raise PackageError(f"Source file missing with exact case {part!r} in {cur}")
        cur = cur / part
    if _is_reparse_or_symlink(cur) or not cur.is_file():
        raise PackageError(f"Source entry is not a regular non-link file: {cur}")
    return cur


def _assert_no_unlisted_files_in_source_dirs(real_root: Path) -> None:
    manifest_set = set(SOURCE_MANIFEST)
    unlisted: List[str] = []
    for scan_rel in SOURCE_SCAN_DIRS:
        scan_dir = real_root / Path(scan_rel)
        if not scan_dir.is_dir():
            raise PackageError(f"Expected source directory missing: {scan_dir}")
        _assert_no_reparse_chain(real_root, scan_dir)
        for dirpath, dirnames, filenames in os.walk(scan_dir, followlinks=False):
            dp = Path(dirpath)
            for dname in dirnames:
                sub = dp / dname
                if _is_reparse_or_symlink(sub):
                    raise PackageError(f"Refusing reparse point inside source tree: {sub}")
                if dname.lower() in DISALLOWED_DIR_NAMES:
                    raise PackageError(f"Disallowed directory inside source tree: {sub}")
            for fname in filenames:
                fpath = dp / fname
                if _is_reparse_or_symlink(fpath):
                    raise PackageError(f"Refusing reparse point inside source tree: {fpath}")
                rel = fpath.relative_to(real_root).as_posix()
                if rel not in manifest_set:
                    unlisted.append(rel)
    if unlisted:
        raise PackageError(f"Unlisted files found in source directories: {sorted(unlisted)}")


def _verify_git_or_nogit_parity(real_root: Path, require_git_parity: bool) -> bool:
    git_marker = real_root / ".git"
    has_git_marker = os.path.lexists(git_marker)
    if has_git_marker:
        top = subprocess.run(
            ["git", "-C", str(real_root), "rev-parse", "--show-toplevel"],
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
        )
        if top.returncode != 0:
            raise PackageError(
                f"Broken or unreadable .git metadata at {git_marker}: {(top.stderr or top.stdout).strip()}"
            )
        top_real = Path(os.path.realpath(top.stdout.strip()))
        if _norm_win_path(top_real) != _norm_win_path(real_root):
            raise PackageError(
                f"Git toplevel {top_real} does not match packaging root {real_root}"
            )
        ls = subprocess.run(
            ["git", "-C", str(real_root), "-c", "core.quotepath=false", "ls-files", "-z"],
            capture_output=True,
        )
        if ls.returncode != 0:
            raise PackageError(
                f"git ls-files failed: {ls.stderr.decode('utf-8', errors='replace').strip()}"
            )
        tracked_raw = [p.decode("utf-8") for p in ls.stdout.split(b"\x00") if p]
        if len(tracked_raw) != len(set(tracked_raw)):
            raise PackageError("Duplicate paths reported by git ls-files")
        tracked_set = set(tracked_raw)
        manifest_set = set(SOURCE_MANIFEST)
        if len(SOURCE_MANIFEST) != len(manifest_set):
            raise PackageError("Duplicate entries in SOURCE_MANIFEST")
        missing_in_manifest = sorted(tracked_set - manifest_set)
        extra_in_manifest = sorted(manifest_set - tracked_set)
        if missing_in_manifest or extra_in_manifest:
            raise PackageError(
                f"SOURCE_MANIFEST / git ls-files mismatch: "
                f"missing_in_manifest={missing_in_manifest}, extra_in_manifest={extra_in_manifest}"
            )
        _assert_no_unlisted_files_in_source_dirs(real_root)
        return True

    if require_git_parity:
        raise PackageError("Git metadata missing while --require-git-parity was requested")
    _assert_no_unlisted_files_in_source_dirs(real_root)
    return False


def _snapshot_source_files(real_root: Path) -> Dict[str, bytes]:
    if len(SOURCE_MANIFEST) != len(set(SOURCE_MANIFEST)):
        raise PackageError("Duplicate entries in SOURCE_MANIFEST")
    snapshots: Dict[str, bytes] = {}
    for rel in sorted(SOURCE_MANIFEST):
        _validate_rel_source_path(rel)
        path = _verify_exact_disk_case(real_root, rel)
        snapshots[rel] = path.read_bytes()
    return snapshots


def _verify_verification_doc_matches_apk(
    verification_bytes: bytes,
    apk_name: str,
    staged_apk_size: int,
    staged_apk_sha256: str,
) -> None:
    text = verification_bytes.decode("utf-8")
    candidate_lines = [
        line for line in text.splitlines() if VERIFICATION_CURRENT_APK_PREFIX_RE.match(line)
    ]
    if len(candidate_lines) != 1:
        raise PackageError(
            f"docs/VERIFICATION.md must contain exactly 1 dedicated current-APK record line "
            f"(found {len(candidate_lines)} line(s) with current-APK prefix)"
        )
    m = VERIFICATION_CURRENT_APK_RE.match(candidate_lines[0])
    if not m:
        raise PackageError(
            f"docs/VERIFICATION.md current-APK line has invalid format: {candidate_lines[0]!r}"
        )
    doc_name, doc_comma_size, doc_plain_size, doc_sha256 = m.groups()
    expected_comma = f"{staged_apk_size:,}"
    expected_plain = str(staged_apk_size)
    if (
        doc_name != apk_name
        or doc_comma_size != expected_comma
        or doc_plain_size != expected_plain
        or doc_sha256 != staged_apk_sha256
    ):
        raise PackageError(
            f"docs/VERIFICATION.md current-APK line mismatch: "
            f"doc=({doc_name}, {doc_comma_size}/{doc_plain_size}, {doc_sha256}) != "
            f"staged=({apk_name}, {expected_comma}/{expected_plain}, {staged_apk_sha256})"
        )


def _build_and_verify_source_zip(
    stage_dir: Path,
    zip_name: str,
    snapshots: Dict[str, bytes],
) -> Tuple[Path, str, int]:
    staged_zip = stage_dir / zip_name
    sorted_keys = sorted(snapshots.keys())
    with zipfile.ZipFile(staged_zip, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as zf:
        for rel in sorted_keys:
            info = zipfile.ZipInfo(ZIP_PREFIX + rel, date_time=ZIP_FIXED_DATE_TIME)
            info.compress_type = zipfile.ZIP_DEFLATED
            info.create_system = 3
            mode = 0o100755 if rel in EXECUTABLE_FILES else 0o100644
            info.external_attr = mode << 16
            zf.writestr(info, snapshots[rel])

    with zipfile.ZipFile(staged_zip, "r") as zf:
        bad_crc = zf.testzip()
        if bad_crc is not None:
            raise PackageError(f"Staged source ZIP failed CRC check on entry: {bad_crc}")
        infos = zf.infolist()
        names = [info.filename for info in infos]
        if len(names) != len(set(names)):
            raise PackageError("Staged source ZIP contains duplicate member names")
        stripped: List[str] = []
        for info in infos:
            if not info.filename.startswith(ZIP_PREFIX):
                raise PackageError(f"ZIP entry missing required prefix {ZIP_PREFIX}: {info.filename}")
            rel = info.filename[len(ZIP_PREFIX) :]
            _validate_rel_source_path(rel)
            expected_mode = 0o100755 if rel in EXECUTABLE_FILES else 0o100644
            actual_mode = (info.external_attr >> 16) & 0o177777
            if actual_mode != expected_mode:
                raise PackageError(
                    f"ZIP entry {rel} has mode {oct(actual_mode)}, expected {oct(expected_mode)}"
                )
            data = zf.read(info.filename)
            if rel not in snapshots or data != snapshots[rel]:
                raise PackageError(f"ZIP entry {rel} content does not match snapshot")
            stripped.append(rel)
        if set(stripped) != set(SOURCE_MANIFEST):
            raise PackageError("Staged source ZIP member set does not match SOURCE_MANIFEST")

    return staged_zip, _sha256_file(staged_zip), staged_zip.stat().st_size


def _parse_version_tuple(version_str: str) -> Tuple[int, int, int]:
    m = SEMVER_RE.match(version_str)
    if not m:
        raise PackageError(f"Invalid version string: {version_str!r}")
    return (int(m.group(1)), int(m.group(2)), int(m.group(3)))


def _classify_dist_entries(
    dist_dir: Path,
    current_version: str,
    target_names: Sequence[str],
) -> Tuple[List[str], List[str]]:
    if not os.path.lexists(dist_dir):
        return [], []
    if _is_reparse_or_symlink(dist_dir) or not dist_dir.is_dir():
        raise PackageError(f"dist path is not a real directory: {dist_dir}")

    target_set = set(target_names)
    current_tuple = _parse_version_tuple(current_version)
    removals: List[str] = []
    unknowns: List[str] = []

    for entry in sorted(os.listdir(dist_dir)):
        full = dist_dir / entry
        if _is_reparse_or_symlink(full):
            raise PackageError(f"Refusing reparse point or symlink in dist/: {full}")
        if entry in target_set:
            if not full.is_file():
                raise PackageError(f"Unexpected non-regular object at target dist path: {full}")
            continue
        if entry in EXPLICIT_STALE_FILES:
            if not full.is_file():
                raise PackageError(f"Unexpected non-regular object at stale dist path: {full}")
            removals.append(entry)
            continue
        m = ARTIFACT_NAME_RE.match(entry)
        if m:
            found_tuple = (int(m.group(1)), int(m.group(2)), int(m.group(3)))
            if found_tuple != current_tuple:
                if not full.is_file():
                    raise PackageError(f"Unexpected non-regular object at old artifact path: {full}")
                removals.append(entry)
                continue
        unknowns.append(entry)

    return removals, unknowns


def _write_journal(
    journal_path: Path,
    payload: Dict[str, object],
    *,
    before_replace: Optional[Callable[[Path, Path], None]] = None,
) -> None:
    data = (json.dumps(payload, indent=2, ensure_ascii=False, sort_keys=True) + "\n").encode("utf-8")
    _atomic_write_bytes(journal_path, data, before_replace=before_replace)


def _read_and_validate_journal(
    journal_path: Path,
    real_root: Path,
    tx_dir: Path,
    *,
    require_backups_if_rollback: bool,
) -> Tuple[Dict[str, object], Path, Path]:
    try:
        payload = json.loads(journal_path.read_text(encoding="utf-8"))
    except Exception as exc:
        raise PackageError(f"Corrupt transaction journal at {journal_path}: {exc}") from exc
    if not isinstance(payload, dict):
        raise PackageError(f"Transaction journal is not a JSON object: {journal_path}")

    if payload.get("version") != 1:
        raise PackageError(f"Unsupported journal version: {payload.get('version')!r}")
    tx_id = payload.get("tx_id")
    if not isinstance(tx_id, str) or not HEX32_RE.match(tx_id):
        raise PackageError(f"Invalid journal tx_id: {tx_id!r}")
    release_version = payload.get("release_version")
    if not isinstance(release_version, str) or not SEMVER_RE.match(release_version):
        raise PackageError(f"Invalid journal release_version: {release_version!r}")
    release_tuple = _parse_version_tuple(release_version)
    expected_targets = {
        f"AHU-Campus-Helper-{release_version}.apk",
        f"AHU-Campus-Helper-{release_version}-source.zip",
        "SHA256SUMS.txt",
        "VERIFICATION.md",
        "使用说明.md",
    }
    status = payload.get("status")
    if status not in ("committing", "committed", "rollback_pending", "rolled_back"):
        raise PackageError(f"Invalid journal status: {status!r}")
    expected_dist = real_root / "dist"
    if os.path.lexists(expected_dist):
        if _is_reparse_or_symlink(expected_dist) or not expected_dist.is_dir():
            raise PackageError(
                f"Refusing reparse point or non-directory at fixed dist path: {expected_dist}"
            )
    dist_rp = payload.get("dist_realpath")
    if not isinstance(dist_rp, str) or not dist_rp:
        raise PackageError("Invalid journal dist_realpath")
    if os.path.normcase(os.path.normpath(dist_rp)) != os.path.normcase(os.path.normpath(str(expected_dist))):
        raise PackageError(f"Journal dist path {dist_rp!r} does not match fixed dist path {expected_dist}")
    dist_dir = expected_dist
    dist_existed_before = payload.get("dist_existed_before")
    if not isinstance(dist_existed_before, bool):
        raise PackageError("Invalid journal dist_existed_before")
    backup_dir_name = payload.get("backup_dir_name")
    expected_backup_dir_name = f"backup-{tx_id}"
    if backup_dir_name != expected_backup_dir_name:
        raise PackageError(
            f"Journal backup_dir_name {backup_dir_name!r} does not match tx_id binding {expected_backup_dir_name!r}"
        )
    backup_dir = tx_dir / backup_dir_name
    if Path(os.path.realpath(backup_dir)).parent != Path(os.path.realpath(tx_dir)):
        raise PackageError(f"Journal backup_dir escapes tx_dir: {backup_dir}")

    orig_all = payload.get("orig_all_entries")
    if not isinstance(orig_all, list) or len(orig_all) != len(set(orig_all)):
        raise PackageError("Invalid journal orig_all_entries")
    for name in orig_all:
        if not _is_valid_bare_filename(name):
            raise PackageError(f"Invalid filename in orig_all_entries: {name!r}")

    orig_manifest = payload.get("orig_manifest")
    if not isinstance(orig_manifest, dict) or not orig_manifest:
        raise PackageError("Invalid journal orig_manifest")
    existed_keys = set()
    for name, meta in orig_manifest.items():
        if not _is_valid_bare_filename(name) or not isinstance(meta, dict):
            raise PackageError(f"Invalid orig_manifest entry: {name!r}")
        existed = meta.get("existed")
        if not isinstance(existed, bool):
            raise PackageError(f"Invalid existed flag in orig_manifest[{name!r}]")
        bname = meta.get("backup_name")
        osha = meta.get("orig_sha256")
        if existed:
            if not isinstance(bname, str) or not SAFE_ASCII_NAME_RE.match(bname):
                raise PackageError(f"Invalid backup_name in orig_manifest[{name!r}]")
            if not isinstance(osha, str) or not HEX64_RE.match(osha):
                raise PackageError(f"Invalid orig_sha256 in orig_manifest[{name!r}]")
            existed_keys.add(name)
        else:
            if bname is not None or osha is not None:
                raise PackageError(f"Unexpected backup/hash for non-existent orig_manifest[{name!r}]")

    if set(orig_all) != existed_keys:
        raise PackageError("Journal orig_all_entries does not match existed orig_manifest keys")
    if not dist_existed_before and existed_keys:
        raise PackageError("Journal claims dist did not exist yet lists existed files")

    new_manifest = payload.get("new_manifest")
    if not isinstance(new_manifest, dict) or set(new_manifest.keys()) != expected_targets:
        raise PackageError(
            f"Journal new_manifest keys {sorted(new_manifest.keys()) if isinstance(new_manifest, dict) else new_manifest!r} "
            f"do not match release contract {sorted(expected_targets)}"
        )
    for name, meta in new_manifest.items():
        if not isinstance(meta, dict):
            raise PackageError(f"Invalid new_manifest entry: {name!r}")
        nsha = meta.get("new_sha256")
        if not isinstance(nsha, str) or not HEX64_RE.match(nsha):
            raise PackageError(f"Invalid new_sha256 in new_manifest[{name!r}]")

    removals = payload.get("removals")
    if not isinstance(removals, list) or len(removals) != len(set(removals)):
        raise PackageError("Invalid journal removals")
    for name in removals:
        if not _is_valid_bare_filename(name):
            raise PackageError(f"Invalid filename in removals: {name!r}")
        if name in new_manifest:
            raise PackageError(f"Removal {name!r} overlaps new_manifest")
        if name not in existed_keys:
            raise PackageError(f"Removal {name!r} not recorded as existed in orig_manifest")
        if name not in EXPLICIT_STALE_FILES:
            am = ARTIFACT_NAME_RE.match(name)
            if not am or (int(am.group(1)), int(am.group(2)), int(am.group(3))) == release_tuple:
                raise PackageError(
                    f"Journal removal {name!r} violates allowed stale artifact naming contract"
                )

    if set(orig_manifest.keys()) != (set(new_manifest.keys()) | set(removals)):
        raise PackageError("Journal orig_manifest keys do not equal new_manifest U removals")

    # Pre-validate ALL required backups before touching dist/ or journal.json.
    if require_backups_if_rollback and status in ("committing", "rollback_pending"):
        if existed_keys:
            if not os.path.lexists(backup_dir) or _is_reparse_or_symlink(backup_dir) or not backup_dir.is_dir():
                raise PackageError(f"Backup directory missing or invalid for rollback: {backup_dir}")
            for name in sorted(existed_keys):
                meta = orig_manifest[name]
                bpath = backup_dir / str(meta["backup_name"])
                if not os.path.lexists(bpath) or _is_reparse_or_symlink(bpath) or not bpath.is_file():
                    raise PackageError(f"Backup file missing or invalid for {name!r}: {bpath}")
                if _sha256_file(bpath) != meta["orig_sha256"]:
                    raise PackageError(f"Backup checksum mismatch for {name!r}: {bpath}")

    return payload, dist_dir, backup_dir


def _tx_temp_prefix(tx_id: str) -> str:
    return f".pkg-tmp-{tx_id}-"


def _cleanup_tx_temp_files_in_dist(dist_dir: Path, tx_id: str) -> None:
    if not os.path.lexists(dist_dir):
        return
    if _is_reparse_or_symlink(dist_dir) or not dist_dir.is_dir():
        raise PackageError(f"dist path is invalid while cleaning tx temp files: {dist_dir}")
    prefix = _tx_temp_prefix(tx_id)
    for entry in sorted(os.listdir(dist_dir)):
        if entry.startswith(prefix) and entry.endswith(".tmp"):
            path = dist_dir / entry
            if _is_reparse_or_symlink(path) or not path.is_file():
                raise PackageError(f"Refusing to remove non-regular tx temp path: {path}")
            path.unlink()


def _cleanup_orphaned_tx_entries(tx_dir: Path, *, include_backups: bool) -> List[str]:
    removed: List[str] = []
    if not os.path.lexists(tx_dir):
        return removed
    if _is_reparse_or_symlink(tx_dir) or not tx_dir.is_dir():
        raise PackageError(f"Invalid transaction directory: {tx_dir}")
    dir_pattern = ORPHAN_PRE_JOURNAL_DIR_RE if include_backups else ORPHAN_STAGE_PREP_DIR_RE
    for entry in sorted(os.listdir(tx_dir)):
        if dir_pattern.match(entry):
            full = tx_dir / entry
            if _is_reparse_or_symlink(full) or not full.is_dir():
                raise PackageError(f"Unexpected non-directory/reparse item in tx_dir: {full}")
            shutil.rmtree(full)
            removed.append(entry)
        elif ORPHAN_JOURNAL_TMP_RE.match(entry):
            full = tx_dir / entry
            if _is_reparse_or_symlink(full) or not full.is_file():
                raise PackageError(f"Unexpected non-file/reparse journal temp item in tx_dir: {full}")
            full.unlink()
            removed.append(entry)
    return removed


def _verify_dist_matches_new(
    dist_dir: Path,
    new_manifest: Dict[str, Dict[str, str]],
    removals: Sequence[str],
) -> None:
    if not dist_dir.is_dir() or _is_reparse_or_symlink(dist_dir):
        raise PackageError(f"dist directory invalid during post-commit verification: {dist_dir}")
    actual = set(os.listdir(dist_dir))
    expected = set(new_manifest.keys())
    if actual != expected:
        raise PackageError(f"dist entries {sorted(actual)} != expected {sorted(expected)}")
    for rem in removals:
        if rem in actual:
            raise PackageError(f"Old file {rem} still present in dist after commit")
    for name, meta in new_manifest.items():
        path = dist_dir / name
        if _is_reparse_or_symlink(path) or not path.is_file():
            raise PackageError(f"Committed dist entry is not a regular file: {path}")
        digest = _sha256_file(path)
        if digest != meta["new_sha256"]:
            raise PackageError(f"Committed dist entry {name} hash {digest} != {meta['new_sha256']}")


def _verify_dist_matches_orig(
    dist_dir: Path,
    orig_manifest: Dict[str, Dict[str, object]],
    orig_all_entries: Sequence[str],
    dist_existed_before: bool,
) -> None:
    if not dist_existed_before:
        if os.path.lexists(dist_dir):
            if _is_reparse_or_symlink(dist_dir) or not dist_dir.is_dir():
                raise PackageError(f"Unexpected non-directory at dist path: {dist_dir}")
            leftovers = sorted(os.listdir(dist_dir))
            if leftovers:
                raise PackageError(
                    f"dist did not exist originally but still contains entries after rollback: {leftovers}"
                )
        return
    if not os.path.lexists(dist_dir) or _is_reparse_or_symlink(dist_dir) or not dist_dir.is_dir():
        raise PackageError(f"Original dist directory missing or invalid after rollback: {dist_dir}")
    actual = set(os.listdir(dist_dir))
    expected = set(orig_all_entries)
    if actual != expected:
        raise PackageError(
            f"dist entries after rollback {sorted(actual)} != original {sorted(expected)}"
        )
    for name in sorted(expected):
        meta = orig_manifest[name]
        path = dist_dir / name
        if _is_reparse_or_symlink(path) or not path.is_file():
            raise PackageError(f"Original dist file invalid after rollback: {path}")
        digest = _sha256_file(path)
        if digest != meta["orig_sha256"]:
            raise PackageError(
                f"Restored dist file {name} hash {digest} != original {meta['orig_sha256']}"
            )


def _cleanup_tx_artifacts(
    journal_path: Path,
    backup_dir: Path,
    hooks: Optional[Dict[str, Callable[[], None]]] = None,
) -> None:
    if os.path.lexists(backup_dir):
        if _is_reparse_or_symlink(backup_dir):
            raise PackageError(f"Refusing to remove reparse point backup dir: {backup_dir}")
        entries = sorted(os.listdir(backup_dir))
        for idx, entry in enumerate(entries):
            ep = backup_dir / entry
            if _is_reparse_or_symlink(ep) or not ep.is_file():
                raise PackageError(f"Refusing to remove unexpected backup entry: {ep}")
            ep.unlink()
            if idx == 0 and hooks and "after_first_backup_unlink" in hooks:
                hooks["after_first_backup_unlink"]()
        backup_dir.rmdir()
    if os.path.lexists(journal_path):
        journal_path.unlink()


def _execute_rollback(
    dist_dir: Path,
    tx_dir: Path,
    journal_path: Path,
    backup_dir: Path,
    journal: Dict[str, object],
    hooks: Optional[Dict[str, Callable[[], None]]] = None,
) -> None:
    tx_id = str(journal["tx_id"])
    orig_manifest = journal["orig_manifest"]
    orig_all = journal["orig_all_entries"]
    dist_existed_before = bool(journal["dist_existed_before"])
    tmp_prefix = _tx_temp_prefix(tx_id)
    rolled_back_persisted = False

    try:
        _cleanup_tx_temp_files_in_dist(dist_dir, tx_id)
        for name in sorted(orig_manifest.keys()):
            meta = orig_manifest[name]
            dest = dist_dir / name
            if meta["existed"]:
                bpath = backup_dir / str(meta["backup_name"])
                if hooks and "before_rollback_restore" in hooks:
                    hooks["before_rollback_restore"]()
                _atomic_copy_file(bpath, dest, tmp_prefix=tmp_prefix)
            else:
                if os.path.lexists(dest):
                    if _is_reparse_or_symlink(dest) or not dest.is_file():
                        raise PackageError(f"Cannot safely remove non-regular rollback path: {dest}")
                    dest.unlink()
        if not dist_existed_before and os.path.lexists(dist_dir):
            if dist_dir.is_dir() and not os.listdir(dist_dir):
                dist_dir.rmdir()
        _verify_dist_matches_orig(dist_dir, orig_manifest, orig_all, dist_existed_before)

        updated = dict(journal)
        updated["status"] = "rolled_back"
        _write_journal(
            journal_path,
            updated,
            before_replace=hooks.get("before_rolled_back_journal_replace") if hooks else None,
        )
        rolled_back_persisted = True
    except Exception as exc:
        if not rolled_back_persisted:
            try:
                pending = dict(journal)
                pending["status"] = "rollback_pending"
                _write_journal(journal_path, pending)
            except Exception:
                pass
            raise PackageError(
                f"Rollback incomplete; backup and journal preserved at {tx_dir}: {exc}"
            ) from exc
        raise

    # Terminal state "rolled_back" is durably persisted on disk; cleanup errors must NEVER
    # overwrite journal.json back to "rollback_pending".
    try:
        if hooks and "after_rolled_back_journal" in hooks:
            hooks["after_rolled_back_journal"]()
        _cleanup_tx_artifacts(journal_path, backup_dir, hooks=hooks)
    except Exception as cleanup_exc:
        raise PackageError(
            f"Rollback succeeded and verified (status='rolled_back'), but cleanup was interrupted; "
            f"run 'python tools/package.py --recover' to finish cleanup: {cleanup_exc}"
        ) from cleanup_exc


def recover_transaction(
    root: Path,
    hooks: Optional[Dict[str, Callable[[], None]]] = None,
) -> str:
    _assert_no_reparse_ancestors(root)
    if not root.is_dir():
        raise PackageError(f"Project root is not a directory: {root}")
    real_root = Path(os.path.realpath(root))
    tx_dir = real_root / ".gradle" / "package-tx"
    journal_path = tx_dir / "journal.json"
    with RepoLock(tx_dir):
        if not os.path.lexists(journal_path):
            cleaned = _cleanup_orphaned_tx_entries(tx_dir, include_backups=True)
            if cleaned:
                print(f"Cleaned orphaned pre-journal entries: {cleaned}")
                return "cleaned_prep"
            print("No pending packaging transaction to recover.")
            return "none"
        journal, dist_dir, backup_dir = _read_and_validate_journal(
            journal_path, real_root, tx_dir, require_backups_if_rollback=True
        )
        tx_id = str(journal["tx_id"])
        status = journal["status"]
        if status == "committed":
            _cleanup_tx_temp_files_in_dist(dist_dir, tx_id)
            _verify_dist_matches_new(dist_dir, journal["new_manifest"], journal["removals"])
            _cleanup_tx_artifacts(journal_path, backup_dir, hooks=hooks)
            _cleanup_orphaned_tx_entries(tx_dir, include_backups=False)
            print("Recovered committed release: verified new dist deliverables and cleaned journal/backup.")
            return "committed"
        if status == "rolled_back":
            _cleanup_tx_temp_files_in_dist(dist_dir, tx_id)
            _verify_dist_matches_orig(
                dist_dir,
                journal["orig_manifest"],
                journal["orig_all_entries"],
                bool(journal["dist_existed_before"]),
            )
            _cleanup_tx_artifacts(journal_path, backup_dir, hooks=hooks)
            _cleanup_orphaned_tx_entries(tx_dir, include_backups=False)
            print("Recovered rolled_back state: verified original dist deliverables and cleaned journal/backup.")
            return "rolled_back"
        _execute_rollback(dist_dir, tx_dir, journal_path, backup_dir, journal, hooks=hooks)
        _cleanup_orphaned_tx_entries(tx_dir, include_backups=False)
        print("Rolled back unfinished release: restored and verified original dist deliverables.")
        return "rolled_back"


def _validate_unsigned_output_dir(real_root: Path, out_dir: Path, overwrite: bool) -> Path:
    _assert_no_reparse_ancestors(out_dir)
    real_dist = real_root / "dist"
    resolved_out = Path(os.path.realpath(out_dir))
    if _paths_overlap(resolved_out, real_dist):
        raise PackageError(f"--unsigned-output-dir must not overlap dist/: {out_dir}")
    if _norm_win_path(resolved_out) == _norm_win_path(real_root):
        raise PackageError(f"--unsigned-output-dir must not be the repository root: {out_dir}")
    if real_root in resolved_out.parents:
        for protected in PROTECTED_REPO_SUBDIRS:
            if _paths_overlap(resolved_out, real_root / protected):
                raise PackageError(
                    f"--unsigned-output-dir overlaps protected directory {protected!r}: {out_dir}"
                )
    if resolved_out in real_root.parents:
        raise PackageError(f"--unsigned-output-dir must not be an ancestor of repository root: {out_dir}")

    if os.path.lexists(out_dir):
        if _is_reparse_or_symlink(out_dir) or not out_dir.is_dir():
            raise PackageError(f"--unsigned-output-dir is not a real directory: {out_dir}")
        if not overwrite and os.listdir(out_dir):
            raise PackageError(
                f"--unsigned-output-dir is not empty (pass --overwrite to replace matching files): {out_dir}"
            )
    return out_dir


def package_project(
    root: Path,
    *,
    unsigned_output_dir: Optional[Path] = None,
    overwrite: bool = False,
    require_git_parity: bool = False,
    hooks: Optional[Dict[str, Callable[[], None]]] = None,
) -> Dict[str, object]:
    _assert_no_reparse_ancestors(root)
    if not root.is_dir():
        raise PackageError(f"Project root is not a directory: {root}")
    real_root = Path(os.path.realpath(root))
    unsigned_mode = unsigned_output_dir is not None

    cfg = _parse_gradle_config(real_root / "app" / "build.gradle")
    version = cfg["versionName"]
    tools, tool_env = _resolve_build_tools(real_root, cfg["buildToolsVersion"])

    if unsigned_mode:
        target_out_dir = _validate_unsigned_output_dir(real_root, unsigned_output_dir, overwrite)
        return _run_packaging_core(
            real_root=real_root,
            cfg=cfg,
            version=version,
            tools=tools,
            tool_env=tool_env,
            unsigned_mode=True,
            unsigned_out_dir=target_out_dir,
            overwrite=overwrite,
            require_git_parity=require_git_parity,
            hooks=hooks,
        )

    tx_dir = real_root / ".gradle" / "package-tx"
    journal_path = tx_dir / "journal.json"
    with RepoLock(tx_dir):
        if os.path.lexists(journal_path):
            raise PackageError(
                f"Unfinished packaging transaction detected at {journal_path}. "
                f"Run 'python tools/package.py --recover' before starting a new release."
            )
        # No journal exists -> dist/ was never touched by any prior run; clean any orphaned pre-journal entries.
        _cleanup_orphaned_tx_entries(tx_dir, include_backups=True)
        return _run_packaging_core(
            real_root=real_root,
            cfg=cfg,
            version=version,
            tools=tools,
            tool_env=tool_env,
            unsigned_mode=False,
            unsigned_out_dir=None,
            overwrite=False,
            require_git_parity=require_git_parity,
            hooks=hooks,
        )


def _run_packaging_core(
    *,
    real_root: Path,
    cfg: Dict[str, str],
    version: str,
    tools: Dict[str, Path],
    tool_env: Dict[str, str],
    unsigned_mode: bool,
    unsigned_out_dir: Optional[Path],
    overwrite: bool,
    require_git_parity: bool,
    hooks: Optional[Dict[str, Callable[[], None]]],
) -> Dict[str, object]:
    git_checked = _verify_git_or_nogit_parity(real_root, require_git_parity=require_git_parity)
    snapshots = _snapshot_source_files(real_root)

    tx_dir = real_root / ".gradle" / "package-tx"
    tx_id = uuid.uuid4().hex
    stage_parent = tx_dir if not unsigned_mode else Path(os.path.realpath(tempfile.gettempdir()))
    stage_parent.mkdir(parents=True, exist_ok=True)
    stage_dir = stage_parent / f"stage-{tx_id}"
    stage_dir.mkdir(parents=True, exist_ok=False)

    try:
        staged_apk, apk_name, apk_size, apk_sha256 = _validate_and_snapshot_apk(
            real_root, cfg, stage_dir, unsigned_mode, tools, tool_env
        )
        if hooks and "after_apk_snapshot" in hooks:
            hooks["after_apk_snapshot"]()

        if not unsigned_mode:
            _verify_verification_doc_matches_apk(
                snapshots["docs/VERIFICATION.md"], apk_name, apk_size, apk_sha256
            )

        zip_name = f"AHU-Campus-Helper-{version}-source.zip"
        staged_zip, zip_sha256, zip_size = _build_and_verify_source_zip(stage_dir, zip_name, snapshots)

        staged_readme = stage_dir / "使用说明.md"
        _atomic_write_bytes(staged_readme, snapshots["README.md"])
        staged_verif = stage_dir / "VERIFICATION.md"
        _atomic_write_bytes(staged_verif, snapshots["docs/VERIFICATION.md"])

        sums_bytes = f"{apk_sha256}  {apk_name}\n{zip_sha256}  {zip_name}\n".encode("ascii")
        staged_sums = stage_dir / "SHA256SUMS.txt"
        _atomic_write_bytes(staged_sums, sums_bytes)

        staged_files: Dict[str, Path] = {
            apk_name: staged_apk,
            zip_name: staged_zip,
            "使用说明.md": staged_readme,
            "VERIFICATION.md": staged_verif,
            "SHA256SUMS.txt": staged_sums,
        }
        new_manifest: Dict[str, Dict[str, str]] = {
            name: {"new_sha256": _sha256_file(path)} for name, path in staged_files.items()
        }

        if unsigned_mode:
            if unsigned_out_dir is None:
                raise PackageError("Internal error: unsigned_out_dir missing")
            unsigned_out_dir.mkdir(parents=True, exist_ok=True)
            for name in sorted(staged_files.keys()):
                dest = unsigned_out_dir / name
                if os.path.lexists(dest):
                    if _is_reparse_or_symlink(dest) or not dest.is_file():
                        raise PackageError(f"Refusing to overwrite non-regular target: {dest}")
                    if not overwrite:
                        raise PackageError(f"Target already exists in unsigned output dir: {dest}")
            for name in sorted(staged_files.keys()):
                _atomic_copy_file(staged_files[name], unsigned_out_dir / name)
            print(f"{apk_name}: {apk_size} bytes; SHA256 {apk_sha256}")
            print(f"{zip_name}: {zip_size} bytes; SHA256 {zip_sha256}")
            print(
                f"Unsigned dev output written to {unsigned_out_dir} "
                f"(git_parity={'yes' if git_checked else 'no-git-manifest'})."
            )
            return {
                "mode": "unsigned",
                "output_dir": str(unsigned_out_dir),
                "apk_name": apk_name,
                "apk_size": apk_size,
                "apk_sha256": apk_sha256,
                "zip_name": zip_name,
                "zip_size": zip_size,
                "zip_sha256": zip_sha256,
                "git_checked": git_checked,
            }

        dist_dir = real_root / "dist"
        dist_existed_before = os.path.lexists(dist_dir)
        removals, unknowns = _classify_dist_entries(dist_dir, version, list(staged_files.keys()))
        if unknowns:
            raise PackageError(
                f"Unknown entries found in dist/ (preserved untouched; handle explicitly): {unknowns}"
            )

        orig_all_entries = sorted(os.listdir(dist_dir)) if dist_existed_before else []
        journal_path = tx_dir / "journal.json"
        prep_dir_name = f"prep-{tx_id}"
        prep_dir = tx_dir / prep_dir_name
        prep_dir.mkdir(parents=True, exist_ok=False)

        affected_names = sorted(set(staged_files.keys()) | set(removals))
        orig_manifest: Dict[str, Dict[str, object]] = {}
        for idx, name in enumerate(affected_names):
            existing = dist_dir / name
            if dist_existed_before and os.path.lexists(existing):
                if _is_reparse_or_symlink(existing) or not existing.is_file():
                    raise PackageError(f"Refusing non-regular existing dist entry: {existing}")
                bname = f"b{idx:03d}_{hashlib.sha256(name.encode('utf-8')).hexdigest()[:12]}.bak"
                orig_sha = _copy_file_verified(existing, prep_dir / bname)
                orig_manifest[name] = {
                    "existed": True,
                    "backup_name": bname,
                    "orig_sha256": orig_sha,
                }
                if idx == 0 and hooks and "after_first_backup_prep" in hooks:
                    hooks["after_first_backup_prep"]()
            else:
                orig_manifest[name] = {
                    "existed": False,
                    "backup_name": None,
                    "orig_sha256": None,
                }

        backup_dir_name = f"backup-{tx_id}"
        backup_dir = tx_dir / backup_dir_name
        os.replace(prep_dir, backup_dir)
        if hooks and "before_initial_journal_write" in hooks:
            hooks["before_initial_journal_write"]()

        journal: Dict[str, object] = {
            "version": 1,
            "tx_id": tx_id,
            "release_version": version,
            "status": "committing",
            "dist_realpath": str(dist_dir),
            "dist_existed_before": dist_existed_before,
            "backup_dir_name": backup_dir_name,
            "orig_all_entries": orig_all_entries,
            "orig_manifest": orig_manifest,
            "new_manifest": new_manifest,
            "removals": sorted(removals),
        }
        _write_journal(
            journal_path,
            journal,
            before_replace=hooks.get("before_initial_journal_replace") if hooks else None,
        )
        # Full schema & backup validation before first mutation of dist/.
        _read_and_validate_journal(journal_path, real_root, tx_dir, require_backups_if_rollback=True)

        if not dist_existed_before:
            dist_dir.mkdir(exist_ok=False)
        if _is_reparse_or_symlink(dist_dir) or not dist_dir.is_dir():
            raise PackageError(f"dist path is not a real directory: {dist_dir}")

        tmp_prefix = _tx_temp_prefix(tx_id)
        committed_persisted = False
        try:
            ordered_targets = sorted(staged_files.keys())
            for idx, name in enumerate(ordered_targets):
                before_rep = (
                    hooks["before_first_dist_replace"]
                    if idx == 0 and hooks and "before_first_dist_replace" in hooks
                    else None
                )
                _atomic_copy_file(
                    staged_files[name],
                    dist_dir / name,
                    tmp_prefix=tmp_prefix,
                    before_replace=before_rep,
                )
                if idx == 0 and hooks and "after_first_replace" in hooks:
                    hooks["after_first_replace"]()
            for idx, old_name in enumerate(sorted(removals)):
                old_path = dist_dir / old_name
                if os.path.lexists(old_path):
                    if _is_reparse_or_symlink(old_path) or not old_path.is_file():
                        raise PackageError(f"Refusing to delete non-regular old file: {old_path}")
                    old_path.unlink()
                if idx == 0 and hooks and "after_first_delete" in hooks:
                    hooks["after_first_delete"]()
            if hooks and "before_post_verify" in hooks:
                hooks["before_post_verify"]()
            _verify_dist_matches_new(dist_dir, new_manifest, removals)
            committed_journal = dict(journal)
            committed_journal["status"] = "committed"
            _write_journal(
                journal_path,
                committed_journal,
                before_replace=hooks.get("before_committed_journal_replace") if hooks else None,
            )
            committed_persisted = True
        except Exception as commit_exc:
            if not committed_persisted:
                _execute_rollback(dist_dir, tx_dir, journal_path, backup_dir, journal, hooks=hooks)
                raise PackageError(
                    f"Release commit failed and original dist/ was rolled back cleanly: {commit_exc}"
                ) from commit_exc
            raise

        # Terminal state "committed" is durably persisted on disk; cleanup errors never roll back.
        try:
            if hooks and "after_committed_journal" in hooks:
                hooks["after_committed_journal"]()
            _cleanup_tx_artifacts(journal_path, backup_dir, hooks=hooks)
            _cleanup_orphaned_tx_entries(tx_dir, include_backups=False)
        except Exception as cleanup_exc:
            raise PackageError(
                f"Release committed and verified (status='committed'), but cleanup was interrupted; "
                f"run 'python tools/package.py --recover' to finish cleanup: {cleanup_exc}"
            ) from cleanup_exc

        print(f"{apk_name}: {apk_size} bytes; SHA256 {apk_sha256}")
        print(f"{zip_name}: {zip_size} bytes; SHA256 {zip_sha256}")
        print(
            f"Source archive: {len(SOURCE_MANIFEST)} files "
            f"(git_parity={'yes' if git_checked else 'no-git-manifest'}); "
            f"removed {len(removals)} stale file(s); dist/ contains exact 5 deliverables."
        )
        return {
            "mode": "release",
            "dist_dir": str(dist_dir),
            "apk_name": apk_name,
            "apk_size": apk_size,
            "apk_sha256": apk_sha256,
            "zip_name": zip_name,
            "zip_size": zip_size,
            "zip_sha256": zip_sha256,
            "removals": sorted(removals),
            "git_checked": git_checked,
        }
    finally:
        if os.path.lexists(stage_dir) and not _is_reparse_or_symlink(stage_dir):
            shutil.rmtree(stage_dir, ignore_errors=True)


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description="Package AHU Campus Helper release deliverables.")
    parser.add_argument(
        "--recover",
        action="store_true",
        help="Finish recovering or cleaning up an interrupted dist/ release transaction.",
    )
    parser.add_argument(
        "--unsigned-output-dir",
        type=Path,
        default=None,
        help="Write an unsigned development release bundle to a separate directory (never touches dist/).",
    )
    parser.add_argument(
        "--overwrite",
        action="store_true",
        help="With --unsigned-output-dir, allow replacing existing regular files matching the 5 output names.",
    )
    parser.add_argument(
        "--require-git-parity",
        action="store_true",
        help="Fail if .git metadata is absent instead of using the bundled SOURCE_MANIFEST.",
    )
    args = parser.parse_args(argv)
    if args.recover and args.unsigned_output_dir is not None:
        parser.error("--recover cannot be combined with --unsigned-output-dir")
    if args.overwrite and args.unsigned_output_dir is None:
        parser.error("--overwrite is only valid with --unsigned-output-dir")

    root = Path(__file__).resolve().parent.parent
    try:
        if args.recover:
            recover_transaction(root)
        else:
            package_project(
                root,
                unsigned_output_dir=args.unsigned_output_dir,
                overwrite=args.overwrite,
                require_git_parity=args.require_git_parity,
            )
    except PackageError as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
