"""Repeatable isolated acceptance test suite for tools/package.py.

Runs exclusively inside temporary isolated copies with synthetic legacy fixtures;
never mutates real dist/, signing keys, git history, phone ADB, or campus network.
Run with: python -B tools/test_package.py
"""
from __future__ import annotations

import hashlib
import importlib.util
import json
import os
import shutil
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

REAL_ROOT = Path(__file__).resolve().parent.parent
PKG_MOD_PATH = REAL_ROOT / "tools" / "package.py"

SYNTHETIC_LEGACY_DIST_FILES = (
    "AHU-Campus-Helper-0.2.0.apk",
    "AHU-Campus-Helper-0.2.0-source.zip",
    "AHU-Campus-Helper-0.3.0.apk",
    "AHU-Campus-Helper-0.3.0-source.zip",
    "AHU-Campus-Helper-0.3.1.apk",
    "AHU-Campus-Helper-0.3.1-source.zip",
    "AHU-Campus-Helper-0.3.2.apk",
    "AHU-Campus-Helper-0.3.2-source.zip",
    "AHU-Campus-Helper-0.4.0.apk",
    "AHU-Campus-Helper-0.4.0-source.zip",
    "注意事项.txt",
)


def load_pkg():
    spec = importlib.util.spec_from_file_location("ahu_package_under_test", str(PKG_MOD_PATH))
    if spec is None or spec.loader is None:
        raise RuntimeError(f"Cannot load {PKG_MOD_PATH}")
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


pkg = load_pkg()


def sha256_file(p: Path) -> str:
    return hashlib.sha256(p.read_bytes()).hexdigest()


def snapshot_dir(d: Path) -> dict[str, str]:
    if not d.exists():
        return {}
    out: dict[str, str] = {}
    for name in sorted(os.listdir(d)):
        full = d / name
        out[name] = sha256_file(full) if full.is_file() else "<DIR>"
    return out


def make_isolated_repo(
    tmp_root: Path,
    name: str,
    *,
    with_git: bool = True,
    seed_dist: bool = True,
    seed_legacy_11: bool = True,
) -> Path:
    repo = tmp_root / name
    repo.mkdir(parents=True, exist_ok=False)
    for rel in pkg.SOURCE_MANIFEST:
        src = REAL_ROOT / rel
        dst = repo / rel
        dst.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(src, dst)
    rel_src = REAL_ROOT / "app" / "build" / "outputs" / "apk" / "release"
    rel_dst = repo / "app" / "build" / "outputs" / "apk" / "release"
    rel_dst.mkdir(parents=True, exist_ok=True)
    shutil.copy2(rel_src / "app-release.apk", rel_dst / "app-release.apk")
    shutil.copy2(rel_src / "output-metadata.json", rel_dst / "output-metadata.json")
    if seed_dist:
        dist_dst = repo / "dist"
        dist_dst.mkdir(exist_ok=True)
        # Seed synthetic prior current-version deliverables so rollback comparisons are always distinct.
        (dist_dst / "AHU-Campus-Helper-0.6.0.apk").write_bytes(b"OLD_060_APK_BYTES")
        (dist_dst / "AHU-Campus-Helper-0.6.0-source.zip").write_bytes(b"OLD_060_ZIP_BYTES")
        (dist_dst / "SHA256SUMS.txt").write_bytes(b"0" * 64 + b"  AHU-Campus-Helper-0.6.0.apk\n")
        (dist_dst / "VERIFICATION.md").write_bytes(b"# old verification\n")
        (dist_dst / "使用说明.md").write_bytes(b"# old readme\n")
        if seed_legacy_11:
            for legacy in SYNTHETIC_LEGACY_DIST_FILES:
                (dist_dst / legacy).write_bytes(f"legacy:{legacy}".encode("utf-8"))
    if with_git:
        subprocess.run(["git", "-C", str(repo), "init", "-q"], check=True)
        subprocess.run(["git", "-C", str(repo), "config", "user.email", "test@local"], check=True)
        subprocess.run(["git", "-C", str(repo), "config", "user.name", "test"], check=True)
        subprocess.run(["git", "-C", str(repo), "config", "core.autocrlf", "false"], check=True)
        subprocess.run(["git", "-C", str(repo), "add", "--", *pkg.SOURCE_MANIFEST], check=True)
    return repo


def expect_error(fn, label: str, contains: str = "") -> None:
    try:
        fn()
    except pkg.PackageError as exc:
        if contains and contains.lower() not in str(exc).lower():
            raise RuntimeError(f"{label}: unexpected error text: {exc}") from exc
        print(f"PASS [reject]: {label}")
        return
    raise RuntimeError(f"{label}: expected PackageError but succeeded")


def make_unsigned_zipaligned_apk(
    signed_apk: Path, out_unsigned: Path, zipalign: Path, env: dict[str, str]
) -> None:
    raw_unaligned = out_unsigned.with_suffix(".unaligned.apk")
    with zipfile.ZipFile(signed_apk, "r") as zin, zipfile.ZipFile(raw_unaligned, "w") as zout:
        for info in zin.infolist():
            if info.filename.upper().startswith("META-INF/") and any(
                info.filename.upper().endswith(ext) for ext in (".SF", ".RSA", ".DSA", ".EC", ".MF")
            ):
                continue
            new_info = zipfile.ZipInfo(info.filename, date_time=info.date_time)
            new_info.compress_type = info.compress_type
            new_info.external_attr = info.external_attr
            zout.writestr(new_info, zin.read(info.filename))
    res = subprocess.run(
        [str(zipalign), "-f", "4", str(raw_unaligned), str(out_unsigned)],
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        env=env,
    )
    raw_unaligned.unlink(missing_ok=True)
    if res.returncode != 0:
        raise RuntimeError(f"zipalign failed: {res.stderr or res.stdout}")


def make_other_cert_signed_apk(
    unsigned_apk: Path, out_signed: Path, tmp_root: Path, apksigner: Path, env: dict[str, str]
) -> None:
    keytool = Path(env["JAVA_HOME"]) / "bin" / ("keytool.exe" if os.name == "nt" else "keytool")
    ks = tmp_root / "other-test.jks"
    if not ks.exists():
        res = subprocess.run(
            [
                str(keytool), "-genkeypair", "-v",
                "-keystore", str(ks), "-storepass", "testpass123",
                "-alias", "other", "-keypass", "testpass123",
                "-keyalg", "RSA", "-keysize", "2048", "-validity", "10",
                "-dname", "CN=OtherTest, O=Test, C=CN",
            ],
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            env=env,
        )
        if res.returncode != 0:
            raise RuntimeError(f"keytool failed: {res.stderr or res.stdout}")
    res = subprocess.run(
        [
            str(apksigner), "sign",
            "--ks", str(ks), "--ks-pass", "pass:testpass123",
            "--ks-key-alias", "other", "--key-pass", "pass:testpass123",
            "--v1-signing-enabled", "false", "--v2-signing-enabled", "true",
            "--out", str(out_signed), str(unsigned_apk),
        ],
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        env=env,
    )
    if res.returncode != 0:
        raise RuntimeError(f"apksigner sign failed: {res.stderr or res.stdout}")


def main() -> int:
    os.environ["CAMPUS_TOOLCHAIN_ROOT"] = str(REAL_ROOT)
    tools, tool_env = pkg._resolve_build_tools(REAL_ROOT, "35.0.0")
    tmp_root = Path(tempfile.mkdtemp(prefix="ahu-pkg-test-"))
    print(f"Isolated acceptance root: {tmp_root}")
    try:
        expected_5 = sorted(
            [
                "AHU-Campus-Helper-0.6.0.apk",
                "AHU-Campus-Helper-0.6.0-source.zip",
                "SHA256SUMS.txt",
                "VERIFICATION.md",
                "使用说明.md",
            ]
        )

        # 1 & 2. Legacy 11 cleanup + deterministic repeat + gradlew/gradlew.bat modes
        r1 = make_isolated_repo(tmp_root, "t01_happy")
        res1 = pkg.package_project(r1)
        if len(res1["removals"]) != 11:
            raise RuntimeError(f"Expected 11 stale removals, got {res1['removals']}")
        if sorted(os.listdir(r1 / "dist")) != expected_5:
            raise RuntimeError(f"Unexpected dist entries: {os.listdir(r1 / 'dist')}")
        with zipfile.ZipFile(r1 / "dist" / "AHU-Campus-Helper-0.6.0-source.zip") as zf:
            if ((zf.getinfo("AHU-Campus-Helper/gradlew").external_attr >> 16) & 0o177777) != 0o100755:
                raise RuntimeError("gradlew mode not 0755")
            if ((zf.getinfo("AHU-Campus-Helper/gradlew.bat").external_attr >> 16) & 0o177777) != 0o100644:
                raise RuntimeError("gradlew.bat mode not 0644")
        res2 = pkg.package_project(r1)
        if res2["removals"] != [] or res1["zip_sha256"] != res2["zip_sha256"]:
            raise RuntimeError("Repeat packaging not deterministic")
        print("PASS: 1-2 (11 stale cleaned, 5 exact deliverables, gradlew 0755, deterministic repeat)")

        # 3-5. Unknown file, leading zero, wrong case, same-name directory
        for idx, (label, setup_fn) in enumerate(
            [
                ("unknown file in dist", lambda r: (r / "dist" / "custom.txt").write_text("keep", encoding="utf-8")),
                ("leading-zero version in dist", lambda r: (r / "dist" / "AHU-Campus-Helper-0.06.0.apk").write_bytes(b"x")),
                ("wrong-case artifact in dist", lambda r: (r / "dist" / "ahu-campus-helper-0.1.0.apk").write_bytes(b"x")),
                ("same-name dir at target", lambda r: ((r / "dist" / "SHA256SUMS.txt").unlink(), (r / "dist" / "SHA256SUMS.txt").mkdir())),
            ],
            start=3,
        ):
            rx = make_isolated_repo(tmp_root, f"t0{idx}_unk")
            setup_fn(rx)
            before = snapshot_dir(rx / "dist")
            expect_error(lambda rx=rx: pkg.package_project(rx), label)
            if snapshot_dir(rx / "dist") != before:
                raise RuntimeError(f"{label}: dist modified on failure")

        # 6. Git parity: untracked file & broken .git gitfile
        r6a = make_isolated_repo(tmp_root, "t06a_untracked")
        (r6a / "docs" / "untracked.md").write_text("oops", encoding="utf-8")
        expect_error(lambda: pkg.package_project(r6a), "untracked file in docs/", "unlisted")

        r6b = make_isolated_repo(tmp_root, "t06b_badgit", with_git=False)
        (r6b / ".git").write_text("gitdir: C:/does/not/exist/.git/worktrees/dead\n", encoding="utf-8")
        expect_error(lambda: pkg.package_project(r6b), "broken .git gitfile", "broken")

        # 7-9. Post-write fault injections cleanly rolled back
        for hook_name in ("after_first_replace", "after_first_delete", "before_post_verify"):
            rf = make_isolated_repo(tmp_root, f"t07_{hook_name}")
            before = snapshot_dir(rf / "dist")
            expect_error(
                lambda rf=rf, h={hook_name: lambda: (_ for _ in ()).throw(RuntimeError("boom"))}: pkg.package_project(rf, hooks=h),
                f"fault injection {hook_name}",
                "rolled back",
            )
            if snapshot_dir(rf / "dist") != before:
                raise RuntimeError(f"{hook_name}: dist not restored")
            if (rf / ".gradle" / "package-tx" / "journal.json").exists():
                raise RuntimeError(f"{hook_name}: journal leftover")
        print("PASS: 7-9 (post-write fault injections rolled back)")

        class CrashSim(BaseException):
            pass

        # 10. Crash mid-committing
        r10 = make_isolated_repo(tmp_root, "t10_crash_committing")
        before10 = snapshot_dir(r10 / "dist")
        try:
            pkg.package_project(r10, hooks={"after_first_replace": lambda: (_ for _ in ()).throw(CrashSim("killed"))})
        except CrashSim:
            pass
        expect_error(lambda: pkg.package_project(r10), "refuse publish while committing pending", "--recover")
        if pkg.recover_transaction(r10) != "rolled_back" or snapshot_dir(r10 / "dist") != before10:
            raise RuntimeError("t10 recovery failed")
        print("PASS: 10 (crash mid-committing recovered to exact old dist)")

        # 11. Crash & OSError after committed written + partial backup deleted -> preserves NEW release
        for tag, exc_cls in (("crash", CrashSim), ("oserror", OSError)):
            r11 = make_isolated_repo(tmp_root, f"t11_committed_{tag}")
            def fail_after_first_unlink(cls=exc_cls):
                raise cls("cleanup interrupted after committed")
            try:
                pkg.package_project(r11, hooks={"after_first_backup_unlink": fail_after_first_unlink})
            except (CrashSim, pkg.PackageError):
                pass
            j11 = json.loads((r11 / ".gradle" / "package-tx" / "journal.json").read_text(encoding="utf-8"))
            if j11["status"] != "committed":
                raise RuntimeError(f"t11_{tag}: status corrupted to {j11['status']}")
            expect_error(lambda r11=r11: pkg.package_project(r11), f"t11_{tag} refuse publish while committed pending", "--recover")
            if pkg.recover_transaction(r11) != "committed":
                raise RuntimeError(f"t11_{tag}: recover did not return committed")
            if sorted(os.listdir(r11 / "dist")) != expected_5:
                raise RuntimeError(f"t11_{tag}: new dist not preserved")
        print("PASS: 11 (crash & OSError during post-committed cleanup preserved NEW release)")

        # 12. Crash & ordinary OSError after rolled_back written + partial backup deleted -> preserves OLD dist & status!
        for tag, exc_cls in (("crash", CrashSim), ("oserror", OSError)):
            r12 = make_isolated_repo(tmp_root, f"t12_rolledback_{tag}")
            before12 = snapshot_dir(r12 / "dist")
            try:
                pkg.package_project(
                    r12,
                    hooks={
                        "after_first_replace": lambda: (_ for _ in ()).throw(RuntimeError("fail commit")),
                        "after_first_backup_unlink": lambda cls=exc_cls: (_ for _ in ()).throw(cls("cleanup interrupted")),
                    },
                )
            except (CrashSim, pkg.PackageError):
                pass
            j12 = json.loads((r12 / ".gradle" / "package-tx" / "journal.json").read_text(encoding="utf-8"))
            if j12["status"] != "rolled_back":
                raise RuntimeError(f"t12_{tag}: rolled_back terminal status overwritten to {j12['status']}!")
            if pkg.recover_transaction(r12) != "rolled_back" or pkg.recover_transaction(r12) != "none":
                raise RuntimeError(f"t12_{tag}: repeatable recover failed")
            if snapshot_dir(r12 / "dist") != before12:
                raise RuntimeError(f"t12_{tag}: old dist not preserved")
        print("PASS: 12 (crash & OSError after rolled_back kept terminal status & preserved OLD dist)")

        # 13. Rollback itself fails -> rollback_pending + backup preserved; later --recover succeeds
        r13 = make_isolated_repo(tmp_root, "t13_rollback_fails")
        before13 = snapshot_dir(r13 / "dist")
        expect_error(
            lambda: pkg.package_project(
                r13,
                hooks={
                    "after_first_replace": lambda: (_ for _ in ()).throw(RuntimeError("commit err")),
                    "before_rollback_restore": lambda: (_ for _ in ()).throw(OSError("file locked")),
                },
            ),
            "rollback failure preserves backup",
            "preserved",
        )
        j13 = json.loads((r13 / ".gradle" / "package-tx" / "journal.json").read_text(encoding="utf-8"))
        if j13["status"] != "rollback_pending":
            raise RuntimeError("t13: expected rollback_pending")
        if pkg.recover_transaction(r13) != "rolled_back" or snapshot_dir(r13 / "dist") != before13:
            raise RuntimeError("t13: subsequent recover failed")
        print("PASS: 13 (rollback failure preserved backup & subsequent --recover succeeded)")

        # 14. Real subprocess os._exit(77) after writing dist temp file before os.replace!
        r14_kill = make_isolated_repo(tmp_root, "t14_real_exit77")
        before14k = snapshot_dir(r14_kill / "dist")
        kill_code = (
            "import os, sys\n"
            "from pathlib import Path\n"
            f"sys.path.insert(0, {str(REAL_ROOT / 'tools')!r})\n"
            "import package as pkg\n"
            "def die_before_replace(tmp, dest):\n"
            "    os._exit(77)\n"
            f"pkg.package_project(Path({str(r14_kill)!r}), hooks={{'before_first_dist_replace': die_before_replace}})\n"
        )
        kproc = subprocess.run([sys.executable, "-B", "-c", kill_code], capture_output=True, text=True)
        if kproc.returncode != 77:
            raise RuntimeError(f"Expected exit code 77, got {kproc.returncode}: {kproc.stderr}")
        if not any(f.startswith(".pkg-tmp-") for f in os.listdir(r14_kill / "dist")):
            raise RuntimeError("Expected orphaned .pkg-tmp-* file in dist after exit 77")
        if pkg.recover_transaction(r14_kill) != "rolled_back":
            raise RuntimeError("t14_kill recover failed")
        if snapshot_dir(r14_kill / "dist") != before14k:
            raise RuntimeError(f"t14_kill dist still dirty after recover: {os.listdir(r14_kill / 'dist')}")
        res14k = pkg.package_project(r14_kill)
        if sorted(os.listdir(r14_kill / "dist")) != expected_5 or len(res14k["removals"]) != 11:
            raise RuntimeError("t14_kill subsequent publish failed")
        print("PASS: 14 (real subprocess exit 77 cleaned orphaned dist temp file & allowed re-publish)")

        # 15. Corrupt journals must NOT mutate dist, journal, or unrelated backup dirs!
        # 15a: Missing orig_sha256 on last existed entry
        r15_corrupt = make_isolated_repo(tmp_root, "t15a_corrupt_missing_sha")
        try:
            pkg.package_project(r15_corrupt, hooks={"after_first_replace": lambda: (_ for _ in ()).throw(CrashSim("killed"))})
        except CrashSim:
            pass
        jpath15 = r15_corrupt / ".gradle" / "package-tx" / "journal.json"
        jdata15 = json.loads(jpath15.read_text(encoding="utf-8"))
        existed_names = sorted(k for k, v in jdata15["orig_manifest"].items() if v["existed"])
        jdata15["orig_manifest"][existed_names[-1]].pop("orig_sha256")
        corrupt_bytes = json.dumps(jdata15, indent=2).encode("utf-8")
        jpath15.write_bytes(corrupt_bytes)
        dist_before_corrupt = snapshot_dir(r15_corrupt / "dist")
        expect_error(lambda: pkg.recover_transaction(r15_corrupt), "corrupt journal (missing orig_sha256)", "orig_sha256")
        if snapshot_dir(r15_corrupt / "dist") != dist_before_corrupt:
            raise RuntimeError("Corrupt journal mutated dist before failing!")
        if jpath15.read_bytes() != corrupt_bytes:
            raise RuntimeError("Corrupt journal was overwritten on validation failure!")

        # 15b: Internally consistent corrupt journal substituting unrelated dist file into new_manifest
        r15b = make_isolated_repo(tmp_root, "t15b_corrupt_contract")
        try:
            pkg.package_project(r15b, hooks={"after_first_replace": lambda: (_ for _ in ()).throw(CrashSim("killed"))})
        except CrashSim:
            pass
        (r15b / "dist" / "keep-sentinel.txt").write_text("do-not-delete", encoding="utf-8")
        jpath15b = r15b / ".gradle" / "package-tx" / "journal.json"
        jdata15b = json.loads(jpath15b.read_text(encoding="utf-8"))
        # Replace SHA256SUMS.txt target with keep-sentinel.txt while keeping set relations internally consistent
        jdata15b["new_manifest"]["keep-sentinel.txt"] = jdata15b["new_manifest"].pop("SHA256SUMS.txt")
        jdata15b["orig_manifest"].pop("SHA256SUMS.txt")
        jdata15b["orig_manifest"]["keep-sentinel.txt"] = {"existed": False, "backup_name": None, "orig_sha256": None}
        jdata15b["orig_all_entries"] = [x for x in jdata15b["orig_all_entries"] if x != "SHA256SUMS.txt"]
        corrupt_b_bytes = json.dumps(jdata15b, indent=2).encode("utf-8")
        jpath15b.write_bytes(corrupt_b_bytes)
        dist_before_15b = snapshot_dir(r15b / "dist")
        expect_error(lambda: pkg.recover_transaction(r15b), "corrupt journal (non-contract target)", "release contract")
        if snapshot_dir(r15b / "dist") != dist_before_15b:
            raise RuntimeError("15b corrupt journal mutated or deleted keep-sentinel.txt in dist!")
        if jpath15b.read_bytes() != corrupt_b_bytes:
            raise RuntimeError("15b corrupt journal was modified on rejection!")

        # 15c: Terminal committed journal hijacked to point at another tx's backup dir -> rejected & unrelated backup preserved!
        r15c = make_isolated_repo(tmp_root, "t15c_hijack_backup")
        try:
            pkg.package_project(
                r15c,
                hooks={"after_first_backup_unlink": lambda: (_ for _ in ()).throw(OSError("stop cleanup"))},
            )
        except pkg.PackageError:
            pass
        tx15c = r15c / ".gradle" / "package-tx"
        other_bdir = tx15c / ("backup-" + "a" * 32)
        other_bdir.mkdir()
        (other_bdir / "sentinel.bak").write_text("other-tx", encoding="utf-8")
        jpath15c = tx15c / "journal.json"
        jdata15c = json.loads(jpath15c.read_text(encoding="utf-8"))
        jdata15c["backup_dir_name"] = other_bdir.name
        hijack_bytes = json.dumps(jdata15c, indent=2).encode("utf-8")
        jpath15c.write_bytes(hijack_bytes)
        dist_before_15c = snapshot_dir(r15c / "dist")
        expect_error(lambda: pkg.recover_transaction(r15c), "terminal journal with mismatched backup_dir_name", "tx_id binding")
        if not (other_bdir / "sentinel.bak").is_file():
            raise RuntimeError("15c deleted unrelated backup directory!")
        if snapshot_dir(r15c / "dist") != dist_before_15c or jpath15c.read_bytes() != hijack_bytes:
            raise RuntimeError("15c modified dist or journal on rejection!")

        # 15d: dist replaced with Windows junction pointing outside repo + journal dist_realpath updated to match target -> REJECTED with zero writes!
        r15d = make_isolated_repo(tmp_root, "t15d_dist_junction")
        kill_after_rep = (
            "import os, sys\n"
            "from pathlib import Path\n"
            f"sys.path.insert(0, {str(REAL_ROOT / 'tools')!r})\n"
            "import package as pkg\n"
            f"pkg.package_project(Path({str(r15d)!r}), hooks={{'after_first_replace': lambda: os._exit(77)}})\n"
        )
        kp15d = subprocess.run([sys.executable, "-B", "-c", kill_after_rep], capture_output=True, text=True)
        if kp15d.returncode != 77:
            raise RuntimeError(f"15d setup expected exit 77, got {kp15d.returncode}")
        ext_dir = tmp_root / "t15d_external_target"
        shutil.move(str(r15d / "dist"), str(ext_dir))
        subprocess.run(["cmd", "/c", "mklink", "/J", str(r15d / "dist"), str(ext_dir)], check=True, capture_output=True)
        jpath15d = r15d / ".gradle" / "package-tx" / "journal.json"
        jdata15d = json.loads(jpath15d.read_text(encoding="utf-8"))
        jdata15d["dist_realpath"] = str(ext_dir)
        j15d_bytes = json.dumps(jdata15d, indent=2).encode("utf-8")
        jpath15d.write_bytes(j15d_bytes)
        ext_before = snapshot_dir(ext_dir)
        expect_error(lambda: pkg.recover_transaction(r15d), "recover refuses dist junction escape", "reparse point")
        if snapshot_dir(ext_dir) != ext_before or jpath15d.read_bytes() != j15d_bytes:
            raise RuntimeError("15d mutated external junction target or journal!")
        os.rmdir(r15d / "dist")

        # 15e: .gradle is a Windows junction pointing outside repo -> BOTH --recover CLI and publish CLI reject with ZERO writes (no package-tx created!)
        for mode_label, cli_args in (("recover", ["--recover"]), ("publish", [])):
            r15e = make_isolated_repo(tmp_root, f"t15e_gradle_junc_{mode_label}")
            ext_g = tmp_root / f"t15e_ext_{mode_label}"
            ext_g.mkdir()
            (ext_g / "sentinel.txt").write_text("untouched", encoding="utf-8")
            ext_g_before = snapshot_dir(ext_g)
            dist_15e_before = snapshot_dir(r15e / "dist")
            subprocess.run(["cmd", "/c", "mklink", "/J", str(r15e / ".gradle"), str(ext_g)], check=True, capture_output=True)
            proc15e = subprocess.run(
                [sys.executable, "-B", str(r15e / "tools" / "package.py"), *cli_args],
                capture_output=True,
                text=True,
                encoding="utf-8",
                errors="replace",
                env={**os.environ, "CAMPUS_TOOLCHAIN_ROOT": str(REAL_ROOT)},
            )
            os.rmdir(r15e / ".gradle")
            if proc15e.returncode == 0:
                raise RuntimeError(f"15e_{mode_label}: expected failure on .gradle junction")
            if snapshot_dir(ext_g) != ext_g_before or (ext_g / "package-tx").exists():
                raise RuntimeError(
                    f"15e_{mode_label}: created package-tx or mutated external target! contents={os.listdir(ext_g)}"
                )
            if snapshot_dir(r15e / "dist") != dist_15e_before:
                raise RuntimeError(f"15e_{mode_label}: dist mutated on .gradle junction rejection!")
        # Positive control: clean repo without .gradle/ creates real .gradle/package-tx cleanly
        r15e_ok = make_isolated_repo(tmp_root, "t15e_clean_no_gradle")
        if (r15e_ok / ".gradle").exists():
            raise RuntimeError("t15e_clean_no_gradle unexpectedly had .gradle")
        pkg.package_project(r15e_ok)
        if not (r15e_ok / ".gradle" / "package-tx" / "package.lock").is_file():
            raise RuntimeError("t15e_clean_no_gradle failed to create real package.lock")
        print("PASS: 15a-15e (corrupt journals, hijacked backup_dir_name, dist junction & .gradle junction zero-write rejected)")

        # 16. Crash BEFORE journal.json (both during prep-* AND real subprocess os._exit(77) after rename to backup-*)
        for has_dist in (True, False):
            r16_prep = make_isolated_repo(tmp_root, f"t16a_prep_{has_dist}", seed_dist=has_dist)
            before16p = snapshot_dir(r16_prep / "dist")
            if has_dist:
                try:
                    pkg.package_project(
                        r16_prep,
                        hooks={"after_first_backup_prep": lambda: (_ for _ in ()).throw(CrashSim("prep crash"))},
                    )
                except CrashSim:
                    pass
                if (r16_prep / ".gradle" / "package-tx" / "journal.json").exists():
                    raise RuntimeError("Journal should not exist yet after prep crash")
                if pkg.recover_transaction(r16_prep) != "cleaned_prep":
                    raise RuntimeError("Expected cleaned_prep from recover_transaction")
            else:
                (r16_prep / ".gradle" / "package-tx" / ("prep-" + "0" * 24 + "deadbeef")).mkdir(parents=True)
                if pkg.recover_transaction(r16_prep) != "cleaned_prep":
                    raise RuntimeError("Expected cleaned_prep when dist absent")
            if snapshot_dir(r16_prep / "dist") != before16p:
                raise RuntimeError("Prep crash modified dist")
            res16p = pkg.package_project(r16_prep)
            if sorted(os.listdir(r16_prep / "dist")) != expected_5:
                raise RuntimeError("Publish after prep recovery failed")

            # 16b: Real subprocess os._exit(77) AFTER os.replace(prep->backup) and BEFORE _write_journal!
            r16b = make_isolated_repo(tmp_root, f"t16b_post_rename_{has_dist}", seed_dist=has_dist)
            before16b = snapshot_dir(r16b / "dist")
            kill_post_rename = (
                "import os, sys\n"
                "from pathlib import Path\n"
                f"sys.path.insert(0, {str(REAL_ROOT / 'tools')!r})\n"
                "import package as pkg\n"
                f"pkg.package_project(Path({str(r16b)!r}), hooks={{'before_initial_journal_write': lambda: os._exit(77)}})\n"
            )
            kp = subprocess.run([sys.executable, "-B", "-c", kill_post_rename], capture_output=True, text=True)
            if kp.returncode != 77:
                raise RuntimeError(f"16b expected exit 77, got {kp.returncode}: {kp.stderr}")
            tx16b = r16b / ".gradle" / "package-tx"
            if (tx16b / "journal.json").exists():
                raise RuntimeError("16b journal should not exist")
            if not any(e.startswith("backup-") for e in os.listdir(tx16b)):
                raise RuntimeError("16b expected orphaned backup-* dir before recover")
            if pkg.recover_transaction(r16b) != "cleaned_prep":
                raise RuntimeError("16b recover did not clean orphaned backup-*")
            if sorted(os.listdir(tx16b)) != ["package.lock"]:
                raise RuntimeError(f"16b tx dir still dirty after recover: {os.listdir(tx16b)}")
            if snapshot_dir(r16b / "dist") != before16b:
                raise RuntimeError("16b dist changed on pre-journal crash/recover")
            # Also verify direct subsequent publish cleans orphaned backup-* when no recover was run first!
            kp2 = subprocess.run([sys.executable, "-B", "-c", kill_post_rename], capture_output=True, text=True)
            if kp2.returncode != 77:
                raise RuntimeError("16b second kill failed")
            pkg.package_project(r16b)
            if sorted(os.listdir(tx16b)) != ["package.lock"] or sorted(os.listdir(r16b / "dist")) != expected_5:
                raise RuntimeError(f"16b direct publish left dirty tx/dist: {os.listdir(tx16b)}")

            # 16c-1: Real subprocess os._exit(77) AFTER fsync of .journal.json.*.tmp and BEFORE os.replace (initial journal)!
            r16c1 = make_isolated_repo(tmp_root, f"t16c1_init_jtmp_{has_dist}", seed_dist=has_dist)
            before16c1 = snapshot_dir(r16c1 / "dist")
            kill_init_jtmp = (
                "import os, sys\n"
                "from pathlib import Path\n"
                f"sys.path.insert(0, {str(REAL_ROOT / 'tools')!r})\n"
                "import package as pkg\n"
                f"pkg.package_project(Path({str(r16c1)!r}), hooks={{'before_initial_journal_replace': lambda t, d: os._exit(77)}})\n"
            )
            kp16c1 = subprocess.run([sys.executable, "-B", "-c", kill_init_jtmp], capture_output=True, text=True)
            if kp16c1.returncode != 77:
                raise RuntimeError(f"16c1 expected exit 77, got {kp16c1.returncode}")
            tx16c1 = r16c1 / ".gradle" / "package-tx"
            if not any(e.startswith(".journal.json.") and e.endswith(".tmp") for e in os.listdir(tx16c1)):
                raise RuntimeError(f"16c1 expected .journal.json.*.tmp in {os.listdir(tx16c1)}")
            if pkg.recover_transaction(r16c1) != "cleaned_prep":
                raise RuntimeError("16c1 recover did not clean pre-journal temp/backup")
            if sorted(os.listdir(tx16c1)) != ["package.lock"] or snapshot_dir(r16c1 / "dist") != before16c1:
                raise RuntimeError(f"16c1 dirty after recover: {os.listdir(tx16c1)}")
            pkg.package_project(r16c1)
            if sorted(os.listdir(tx16c1)) != ["package.lock"] or sorted(os.listdir(r16c1 / "dist")) != expected_5:
                raise RuntimeError(f"16c1 dirty after republish: {os.listdir(tx16c1)}")

        # 16c-2: Real subprocess os._exit(77) BEFORE os.replace of committed journal -> recover rolls back & cleans .journal.json.*.tmp!
        r16c2 = make_isolated_repo(tmp_root, "t16c2_committed_jtmp")
        before16c2 = snapshot_dir(r16c2 / "dist")
        kill_comm_jtmp = (
            "import os, sys\n"
            "from pathlib import Path\n"
            f"sys.path.insert(0, {str(REAL_ROOT / 'tools')!r})\n"
            "import package as pkg\n"
            f"pkg.package_project(Path({str(r16c2)!r}), hooks={{'before_committed_journal_replace': lambda t, d: os._exit(77)}})\n"
        )
        if subprocess.run([sys.executable, "-B", "-c", kill_comm_jtmp], capture_output=True, text=True).returncode != 77:
            raise RuntimeError("16c2 expected exit 77")
        tx16c2 = r16c2 / ".gradle" / "package-tx"
        if not any(e.startswith(".journal.json.") and e.endswith(".tmp") for e in os.listdir(tx16c2)):
            raise RuntimeError("16c2 expected .journal.json.*.tmp")
        if pkg.recover_transaction(r16c2) != "rolled_back":
            raise RuntimeError("16c2 recover failed")
        if sorted(os.listdir(tx16c2)) != ["package.lock"] or snapshot_dir(r16c2 / "dist") != before16c2:
            raise RuntimeError(f"16c2 dirty after recover: {os.listdir(tx16c2)}")

        # 16c-3: Real subprocess os._exit(77) BEFORE os.replace of rolled_back journal -> recover finishes & cleans .journal.json.*.tmp!
        r16c3 = make_isolated_repo(tmp_root, "t16c3_rolledback_jtmp")
        before16c3 = snapshot_dir(r16c3 / "dist")
        kill_rb_jtmp = (
            "import os, sys\n"
            "from pathlib import Path\n"
            f"sys.path.insert(0, {str(REAL_ROOT / 'tools')!r})\n"
            "import package as pkg\n"
            "hooks = {\n"
            "    'after_first_replace': lambda: (_ for _ in ()).throw(RuntimeError('trigger rollback')),\n"
            "    'before_rolled_back_journal_replace': lambda t, d: os._exit(77),\n"
            "}\n"
            f"pkg.package_project(Path({str(r16c3)!r}), hooks=hooks)\n"
        )
        if subprocess.run([sys.executable, "-B", "-c", kill_rb_jtmp], capture_output=True, text=True).returncode != 77:
            raise RuntimeError("16c3 expected exit 77")
        tx16c3 = r16c3 / ".gradle" / "package-tx"
        if not any(e.startswith(".journal.json.") and e.endswith(".tmp") for e in os.listdir(tx16c3)):
            raise RuntimeError("16c3 expected .journal.json.*.tmp")
        if pkg.recover_transaction(r16c3) != "rolled_back":
            raise RuntimeError("16c3 recover failed")
        if sorted(os.listdir(tx16c3)) != ["package.lock"] or snapshot_dir(r16c3 / "dist") != before16c3:
            raise RuntimeError(f"16c3 dirty after recover: {os.listdir(tx16c3)}")
        print("PASS: 16a-16c (pre-journal prep/backup-* & all 3 .journal.json.*.tmp atomic-replace crashes cleanly recovered)")

        # 17. Concurrent live process OS lock rejection
        r17_lock = make_isolated_repo(tmp_root, "t17_concurrent")
        before17l = snapshot_dir(r17_lock / "dist")
        holder_code = (
            "import sys, time\n"
            "from pathlib import Path\n"
            f"sys.path.insert(0, {str(REAL_ROOT / 'tools')!r})\n"
            "import package as pkg\n"
            f"tx = Path({str(r17_lock / '.gradle' / 'package-tx')!r})\n"
            "with pkg.RepoLock(tx):\n"
            "    print('LOCKED', flush=True)\n"
            "    time.sleep(8)\n"
        )
        proc = subprocess.Popen(
            [sys.executable, "-B", "-c", holder_code],
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            text=True,
        )
        try:
            line = proc.stdout.readline().strip()
            if line != "LOCKED":
                raise RuntimeError(f"Lock holder failed: {proc.stderr.read()}")
            expect_error(lambda: pkg.package_project(r17_lock), "concurrent publisher rejected", "holds")
            if snapshot_dir(r17_lock / "dist") != before17l:
                raise RuntimeError("Concurrent rejection touched dist")
        finally:
            proc.terminate()
            proc.wait(timeout=5)
        print("PASS: 17 (concurrent OS lock rejected second process)")

        # 18. VERIFICATION.md current-APK binding (mismatched line AND duplicate malformed current-APK line!)
        r18_doc = make_isolated_repo(tmp_root, "t18a_verif_binding")
        before18d = snapshot_dir(r18_doc / "dist")
        real_sha = sha256_file(r18_doc / "app" / "build" / "outputs" / "apk" / "release" / "app-release.apk")
        fake_sha = "f" * 64
        vpath = r18_doc / "docs" / "VERIFICATION.md"
        vtext = vpath.read_text(encoding="utf-8")
        vtext_bad = vtext.replace(real_sha, fake_sha, 1) + f"\n- 历史构建记录：`71,624` 字节 `{real_sha}`。\n"
        vpath.write_text(vtext_bad, encoding="utf-8")
        expect_error(lambda: pkg.package_project(r18_doc), "VERIFICATION current-APK line mismatch", "current-apk line mismatch")
        if snapshot_dir(r18_doc / "dist") != before18d:
            raise RuntimeError("VERIFICATION mismatch touched dist")

        r18b_dup = make_isolated_repo(tmp_root, "t18b_verif_dup_prefix")
        before18b = snapshot_dir(r18b_dup / "dist")
        vpath_b = r18b_dup / "docs" / "VERIFICATION.md"
        vpath_b.write_text(vtext + "\n- 当前发布 APK：旧记录占位\n", encoding="utf-8")
        expect_error(lambda: pkg.package_project(r18b_dup), "VERIFICATION duplicate current-APK prefix line", "current-apk prefix")
        if snapshot_dir(r18b_dup / "dist") != before18b:
            raise RuntimeError("VERIFICATION duplicate prefix touched dist")
        print("PASS: 18a-18b (VERIFICATION current-APK binding & duplicate prefix rejection)")

        # 19. Different valid self-signed cert rejected by pinned cert gate
        unsigned_apk = tmp_root / "app-release-unsigned.apk"
        make_unsigned_zipaligned_apk(
            REAL_ROOT / "app" / "build" / "outputs" / "apk" / "release" / "app-release.apk",
            unsigned_apk,
            tools["zipalign"],
            tool_env,
        )
        other_cert_apk = tmp_root / "other-cert-release.apk"
        make_other_cert_signed_apk(unsigned_apk, other_cert_apk, tmp_root, tools["apksigner"], tool_env)
        r19 = make_isolated_repo(tmp_root, "t19_other_cert")
        before19 = snapshot_dir(r19 / "dist")
        shutil.copy2(other_cert_apk, r19 / "app" / "build" / "outputs" / "apk" / "release" / "app-release.apk")
        expect_error(lambda: pkg.package_project(r19), "other valid cert rejected", "pinned release certificate")
        if snapshot_dir(r19 / "dist") != before19:
            raise RuntimeError("Other cert rejection touched dist")

        # 20. Post-snapshot build APK tampering ignored
        r20 = make_isolated_repo(tmp_root, "t20_toctou")
        expected_apk_sha = sha256_file(r20 / "app" / "build" / "outputs" / "apk" / "release" / "app-release.apk")
        res20 = pkg.package_project(
            r20,
            hooks={
                "after_apk_snapshot": lambda: (
                    r20 / "app" / "build" / "outputs" / "apk" / "release" / "app-release.apk"
                ).write_bytes(b"TAMPERED")
            },
        )
        if res20["apk_sha256"] != expected_apk_sha or sha256_file(r20 / "dist" / "AHU-Campus-Helper-0.6.0.apk") != expected_apk_sha:
            raise RuntimeError("t20 published tampered APK")
        print("PASS: 20 (post-snapshot build dir tampering ignored)")

        # 21. Extracted no-.git source ZIP mode & unlisted file guard
        r21_extract = tmp_root / "t21_extracted"
        with zipfile.ZipFile(r1 / "dist" / "AHU-Campus-Helper-0.6.0-source.zip") as zf:
            zf.extractall(r21_extract)
        r21 = r21_extract / "AHU-Campus-Helper"
        rel21 = r21 / "app" / "build" / "outputs" / "apk" / "release"
        rel21.mkdir(parents=True, exist_ok=True)
        shutil.copy2(REAL_ROOT / "app" / "build" / "outputs" / "apk" / "release" / "app-release.apk", rel21 / "app-release.apk")
        shutil.copy2(REAL_ROOT / "app" / "build" / "outputs" / "apk" / "release" / "output-metadata.json", rel21 / "output-metadata.json")
        expect_error(lambda: pkg.package_project(r21, require_git_parity=True), "no-.git with --require-git-parity", "missing")
        res21 = pkg.package_project(r21)
        if res21["git_checked"] or res21["zip_sha256"] != res1["zip_sha256"]:
            raise RuntimeError("t21 no-git packaging mismatch")
        (r21 / "docs" / "extra.md").write_text("unlisted", encoding="utf-8")
        expect_error(lambda: pkg.package_project(r21), "no-.git with unlisted docs/extra.md", "unlisted")
        print("PASS: 21 (extracted no-.git source ZIP mode & unlisted file guard)")

        # 22-24. --unsigned-output-dir: signed APK rejected, corrupted-magic signing block rejected, path boundaries, overwrite link guard, metadata checks
        r22 = make_isolated_repo(tmp_root, "t22_unsigned")
        before22 = snapshot_dir(r22 / "dist")
        expect_error(
            lambda: pkg.package_project(r22, unsigned_output_dir=tmp_root / "u_signed_rej"),
            "signed APK rejected in unsigned mode",
            "gap",
        )
        # Corrupted APK Signing Block magic (same apksigner error as unsigned, caught by structural pre-CD gap!)
        corrupt_sig_apk = tmp_root / "corrupt-sig-block.apk"
        raw_signed = bytearray((REAL_ROOT / "app" / "build" / "outputs" / "apk" / "release" / "app-release.apk").read_bytes())
        magic_idx = raw_signed.find(b"APK Sig Block 42")
        if magic_idx < 0:
            raise RuntimeError("Expected APK Sig Block 42 in signed APK")
        raw_signed[magic_idx] ^= 0xFF
        corrupt_sig_apk.write_bytes(raw_signed)
        rel22 = r22 / "app" / "build" / "outputs" / "apk" / "release"
        shutil.copy2(corrupt_sig_apk, rel22 / "app-release.apk")
        expect_error(
            lambda: pkg.package_project(r22, unsigned_output_dir=tmp_root / "u_corrupt_sig"),
            "corrupted APK Signing Block rejected in unsigned mode",
            "gap",
        )

        # Genuine unsigned zipaligned APK
        (rel22 / "app-release.apk").unlink()
        shutil.copy2(unsigned_apk, rel22 / "app-release-unsigned.apk")
        meta22 = json.loads((rel22 / "output-metadata.json").read_text(encoding="utf-8"))
        meta22["elements"][0]["outputFile"] = "app-release-unsigned.apk"
        (rel22 / "output-metadata.json").write_text(json.dumps(meta22), encoding="utf-8")

        expect_error(lambda: pkg.package_project(r22, unsigned_output_dir=r22 / "dist"), "unsigned -> dist")
        expect_error(lambda: pkg.package_project(r22, unsigned_output_dir=r22 / "dist" / "sub"), "unsigned -> dist/sub")
        expect_error(lambda: pkg.package_project(r22, unsigned_output_dir=r22), "unsigned -> repo root")
        junc = tmp_root / "junc_to_dist"
        subprocess.run(["cmd", "/c", "mklink", "/J", str(junc), str(r22 / "dist")], check=True, capture_output=True)
        expect_error(lambda: pkg.package_project(r22, unsigned_output_dir=junc), "unsigned -> junction to dist")
        os.rmdir(junc)

        u_ok = tmp_root / "u_ok"
        res_u = pkg.package_project(r22, unsigned_output_dir=u_ok)
        if res_u["mode"] != "unsigned" or not (u_ok / "AHU-Campus-Helper-0.6.0-unsigned.apk").is_file():
            raise RuntimeError("Unsigned mode failed on valid dir")
        (u_ok / "unrelated.txt").write_text("keep-me", encoding="utf-8")
        expect_error(lambda: pkg.package_project(r22, unsigned_output_dir=u_ok, overwrite=False), "unsigned non-empty without --overwrite")
        pkg.package_project(r22, unsigned_output_dir=u_ok, overwrite=True)
        if (u_ok / "unrelated.txt").read_text(encoding="utf-8") != "keep-me":
            raise RuntimeError("Unrelated file modified on --overwrite")
        victim_dir = tmp_root / "victim_target"
        victim_dir.mkdir()
        (u_ok / "SHA256SUMS.txt").unlink()
        subprocess.run(["cmd", "/c", "mklink", "/J", str(u_ok / "SHA256SUMS.txt"), str(victim_dir)], check=True, capture_output=True)
        expect_error(lambda: pkg.package_project(r22, unsigned_output_dir=u_ok, overwrite=True), "unsigned --overwrite refuses reparse target")
        os.rmdir(u_ok / "SHA256SUMS.txt")

        meta_bad1 = json.loads(json.dumps(meta22))
        meta_bad1["elements"][0]["outputFile"] = "../evil.apk"
        (rel22 / "output-metadata.json").write_text(json.dumps(meta_bad1), encoding="utf-8")
        expect_error(lambda: pkg.package_project(r22, unsigned_output_dir=tmp_root / "u_meta1"), "metadata traversal")

        meta_bad2 = json.loads(json.dumps(meta22))
        meta_bad2["elements"].append(dict(meta22["elements"][0]))
        (rel22 / "output-metadata.json").write_text(json.dumps(meta_bad2), encoding="utf-8")
        expect_error(lambda: pkg.package_project(r22, unsigned_output_dir=tmp_root / "u_meta2"), "metadata multiple elements")

        if snapshot_dir(r22 / "dist") != before22:
            raise RuntimeError("Unsigned mode touched dist")
        print("PASS: 22-24 (unsigned boundaries, structural signing-block check, overwrite link guard, metadata checks)")
        print("ALL 31 ISOLATED PACKAGE ACCEPTANCE SCENARIOS PASSED!")
        return 0
    finally:
        shutil.rmtree(tmp_root, ignore_errors=True)


if __name__ == "__main__":
    raise SystemExit(main())
