#!/usr/bin/env python3
"""维护 Fork 仓库（wuaisaber/legado-with-MD3）的本地工具。

子命令：
  check            校验 Fork 不变量：更新源、仓库链接、敏感文件、update-manifests 清单
  verify-apk       校验 release APK：版本号/versionName、签名指纹、内嵌仓库地址
  prepare-assets   按更新器命名规范整理发布资产并生成 SHA256SUMS.txt
  sync-manifest    从 GitHub Release 生成 official.json；默认只预览，加 --apply 才提交到 update-manifests 分支
"""

from __future__ import annotations

import argparse
import base64
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import urllib.error
import urllib.request
import zipfile
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
FORK_REPO = "wuaisaber/legado-with-MD3"
UPSTREAM_REPO = "HapeLee/legado-with-MD3"
EXPECTED_PACKAGE = "io.legato.kazusa"
EXPECTED_CERT_SHA256 = "6d6535e059c144e026add5ab55a5b7b87e501e0de8a820dbf3d7b589d3e0b03d"
ANDROID_APK_MIME = "application/vnd.android.package-archive"
MANIFEST_BRANCH = "update-manifests"
ALLOWED_TRACKED_KEYSTORE = ".github/workflows/legado.jks"  # 上游历史遗留文件，不是本 Fork 的签名密钥
ABIS = ("arm64-v8a", "armeabi-v7a", "universal")
GRADLE_APK_SOURCES = {
    "arm64-v8a": "app-app-core-arm64-v8a-release.apk",
    "armeabi-v7a": "app-app-core-armeabi-v7a-release.apk",
    "universal": "app-app-core-universal-release.apk",
}

try:
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    sys.stderr.reconfigure(encoding="utf-8", errors="replace")
except Exception:
    pass


def fail(message: str) -> None:
    print(f"错误：{message}", file=sys.stderr)
    raise SystemExit(1)


def git(*args: str, check: bool = True) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        ["git", *args],
        cwd=REPO_ROOT,
        text=True,
        encoding="utf-8",
        errors="replace",
        capture_output=True,
        check=check,
    )


def find_android_tool(name: str) -> Path | None:
    roots = [os.environ.get("ANDROID_HOME"), os.environ.get("ANDROID_SDK_ROOT")]
    candidates: list[Path] = []
    for root in filter(None, roots):
        build_tools = Path(root) / "build-tools"
        if not build_tools.is_dir():
            continue
        for version_dir in build_tools.iterdir():
            for suffix in ("", ".exe", ".bat"):
                tool = version_dir / f"{name}{suffix}"
                if tool.is_file():
                    candidates.append(tool)
    if not candidates:
        return None

    def version_key(path: Path) -> tuple:
        parts = re.findall(r"\d+", path.parent.name)
        return tuple(int(p) for p in parts) or (0,)

    return max(candidates, key=version_key)


def run_tool(tool: Path, args: list[str]) -> subprocess.CompletedProcess[str]:
    if tool.suffix.lower() == ".bat":
        cmd = ["cmd", "/c", str(tool), *args]
    else:
        cmd = [str(tool), *args]
    return subprocess.run(cmd, text=True, encoding="utf-8", errors="replace", capture_output=True)


def verify_apk_file(
    apk: Path,
    expect_version: str | None = None,
    expect_code: int | None = None,
) -> list[str]:
    failures: list[str] = []
    if not apk.is_file():
        return [f"APK 不存在：{apk}"]

    aapt2 = find_android_tool("aapt2")
    apksigner = find_android_tool("apksigner")
    if aapt2 is None:
        failures.append("找不到 aapt2，请设置 ANDROID_HOME 或 ANDROID_SDK_ROOT")
    else:
        result = run_tool(aapt2, ["dump", "badging", str(apk)])
        match = re.search(
            r"package: name='([^']+)' versionCode='([^']+)' versionName='([^']+)'",
            result.stdout,
        )
        if result.returncode != 0 or match is None:
            failures.append(f"aapt2 解析失败：{result.stderr.strip() or result.stdout.strip()}")
        else:
            package, version_code, version_name = match.groups()
            print(f"  package={package} versionCode={version_code} versionName={version_name}")
            if package != EXPECTED_PACKAGE:
                failures.append(f"包名不符：期望 {EXPECTED_PACKAGE}，实际 {package}")
            if expect_version and version_name != expect_version:
                failures.append(f"versionName 不符：期望 {expect_version}，实际 {version_name}")
            if expect_code is not None and version_code != str(expect_code):
                failures.append(f"versionCode 不符：期望 {expect_code}，实际 {version_code}")

    if apksigner is None:
        failures.append("找不到 apksigner，请设置 ANDROID_HOME 或 ANDROID_SDK_ROOT")
    else:
        result = run_tool(apksigner, ["verify", "--print-certs", str(apk)])
        match = re.search(r"certificate SHA-256 digest:\s*([0-9a-fA-F]+)", result.stdout)
        if result.returncode != 0 or match is None:
            failures.append(f"apksigner 验签失败：{result.stderr.strip() or result.stdout.strip()}")
        else:
            digest = match.group(1).lower()
            print(f"  signer sha256={digest}")
            if digest != EXPECTED_CERT_SHA256:
                failures.append(f"签名指纹不符：期望 {EXPECTED_CERT_SHA256}，实际 {digest}")

    try:
        with zipfile.ZipFile(apk) as archive:
            fork_refs = 0
            upstream_refs = 0
            for name in archive.namelist():
                if name.endswith(".dex"):
                    data = archive.read(name)
                    fork_refs += data.count(FORK_REPO.encode())
                    upstream_refs += data.count(UPSTREAM_REPO.encode())
        print(f"  dex repo refs: fork={fork_refs} upstream={upstream_refs}")
        if fork_refs == 0:
            failures.append("APK 内没有找到本 Fork 的更新仓库地址，更新检查不会指向本仓库")
        if upstream_refs > 0:
            failures.append("APK 内仍包含上游仓库地址 HapeLee/legado-with-MD3")
    except zipfile.BadZipFile:
        failures.append(f"不是有效的 APK/ZIP：{apk}")

    return failures


def check_source_invariants() -> list[tuple[str, list[str]]]:
    results: list[tuple[str, list[str]]] = []

    update_file = REPO_ROOT / "app/src/main/java/io/legado/app/help/update/AppUpdateGitHub.kt"
    failures: list[str] = []
    if not update_file.is_file():
        failures.append("缺少 AppUpdateGitHub.kt")
    else:
        text = update_file.read_text(encoding="utf-8")
        if not re.search(r'repoPath\s*=\s*"wuaisaber/legado-with-MD3"', text):
            failures.append("AppUpdateGitHub.repoPath 未指向 wuaisaber/legado-with-MD3")
        if "HapeLee/legado-with-MD3" in text:
            failures.append("AppUpdateGitHub.kt 仍包含上游仓库地址")
    results.append(("更新检查指向本 Fork", failures))

    strings_file = REPO_ROOT / "app/src/main/res/values/non_translat.xml"
    failures = []
    if not strings_file.is_file():
        failures.append("缺少 values/non_translat.xml")
    else:
        text = strings_file.read_text(encoding="utf-8")
        match = re.search(r'name="github_url"[^>]*>([^<]+)<', text)
        expected = f"https://github.com/{FORK_REPO}"
        if match is None or match.group(1).strip() != expected:
            failures.append(f"github_url 不是 {expected}")
    results.append(("关于页 github_url 指向本 Fork", failures))

    failures = []
    for relative in (
        "app/src/main/java/io/legado/app/ui/about/AboutScreen.kt",
        "app/src/main/java/io/legado/app/ui/about/MiuixAboutScreen.kt",
    ):
        path = REPO_ROOT / relative
        if path.is_file() and "HapeLee/legado-with-MD3" in path.read_text(encoding="utf-8"):
            failures.append(f"{relative} 仍包含上游仓库链接")
    results.append(("关于页源码链接指向本 Fork", failures))

    return results


def check_tracked_files() -> list[tuple[str, list[str]]]:
    failures: list[str] = []
    tracked = git("ls-files", "-z").stdout.split("\0")
    for raw in filter(None, tracked):
        path = raw.replace("\\", "/")
        lower = path.lower()
        name = Path(path).name.lower()
        if path == ALLOWED_TRACKED_KEYSTORE:
            continue
        if lower.endswith((".jks", ".keystore", ".p12", ".pfx")):
            failures.append(f"仓库跟踪了密钥/证书文件：{path}")
        if name in {"local.properties", "keystore.properties"} or name.startswith(".env"):
            failures.append(f"仓库跟踪了本地/环境配置文件：{path}")
        if lower.endswith((".apk", ".aab")):
            failures.append(f"仓库跟踪了构建产物：{path}")
        if lower.startswith("build/") or "/build/" in lower:
            failures.append(f"仓库跟踪了构建目录：{path}")
    return [("未跟踪密钥、本地配置与构建产物", failures)]


def check_manifest(require_manifest: bool) -> list[tuple[str, list[str]]]:
    failures: list[str] = []
    ref = None
    content = None
    for candidate in (f"origin/{MANIFEST_BRANCH}", MANIFEST_BRANCH):
        result = git("show", f"{candidate}:official.json", check=False)
        if result.returncode == 0:
            ref = candidate
            content = result.stdout
            break
    if content is None:
        if require_manifest:
            failures.append(
                f"找不到 {MANIFEST_BRANCH}:official.json，请先执行 "
                f"git fetch origin {MANIFEST_BRANCH}"
            )
        else:
            print(f"  [跳过] 未获取 {MANIFEST_BRANCH} 分支，跳过清单校验")
            return [("更新清单指向本 Fork", failures)]

    try:
        manifest = json.loads(content)
    except json.JSONDecodeError as error:
        failures.append(f"official.json 不是合法 JSON：{error}")
        return [("更新清单指向本 Fork", failures)]

    tag = manifest.get("tag_name", "")
    if not re.fullmatch(r"\d+\.\d+\.\d+-custom", tag):
        failures.append(f"tag_name 不符合 x.y.z-custom：{tag!r}")
    if manifest.get("prerelease") is not False:
        failures.append("official.json 的 prerelease 必须为 false")
    assets = manifest.get("assets") or []
    if not assets:
        failures.append("official.json 没有 assets")
    for asset in assets:
        name = asset.get("name", "")
        match = re.fullmatch(r"legado-(.+)-core-(arm64-v8a|armeabi-v7a|universal)\.apk", name)
        if match is None or match.group(1) != tag:
            failures.append(f"资产命名不符合 legado-{tag}-core-<abi>.apk：{name}")
        url = asset.get("browser_download_url", "")
        if not url.startswith(f"https://github.com/{FORK_REPO}/releases/download/"):
            failures.append(f"资产下载地址未指向本 Fork：{url}")
        if asset.get("content_type") != ANDROID_APK_MIME:
            failures.append(f"资产 content_type 不是 Android 安装包：{name}")
        if asset.get("state") != "uploaded":
            failures.append(f"资产状态不是 uploaded：{name}")
    if "HapeLee" in content:
        failures.append("official.json 仍包含上游仓库地址")

    beta = git("cat-file", "-e", f"{ref}:beta.json", check=False)
    if beta.returncode == 0:
        failures.append(f"{MANIFEST_BRANCH} 分支仍存在 beta.json，可能泄露上游 beta 版本")

    if not failures:
        print(f"  manifest ref={ref} tag={tag} assets={len(assets)}")
    return [("更新清单指向本 Fork", failures)]


def command_check(args: argparse.Namespace) -> int:
    print("== Fork 不变量检查 ==")
    results = (
        check_source_invariants()
        + check_tracked_files()
        + check_manifest(args.require_manifest)
    )

    diff_check = git("diff", "--check", check=False)
    results.append(
        (
            "无空白/冲突标记问题",
            [diff_check.stdout.strip()] if diff_check.returncode != 0 else [],
        )
    )

    failed = 0
    for name, failures in results:
        if failures:
            failed += 1
            print(f"[FAIL] {name}")
            for item in failures:
                print(f"       - {item}")
        else:
            print(f"[ OK ] {name}")

    if failed:
        print(f"\n检查未通过：{failed} 项失败")
        return 1
    print("\n全部检查通过")
    return 0


def command_verify_apk(args: argparse.Namespace) -> int:
    apk = Path(args.apk).resolve()
    print(f"== 校验 APK：{apk} ==")
    failures = verify_apk_file(apk, args.expect_version, args.expect_code)
    if failures:
        for item in failures:
            print(f"[FAIL] {item}")
        return 1
    print("[ OK ] APK 校验通过")
    return 0


def command_prepare_assets(args: argparse.Namespace) -> int:
    version = args.version
    if not re.fullmatch(r"\d+\.\d+\.\d+-custom", version):
        fail("版本号必须形如 3.26.36-custom")
    source_dir = Path(args.source_dir).resolve()
    out_dir = (
        Path(args.out_dir).resolve()
        if args.out_dir
        else REPO_ROOT / "build" / "release-assets" / version
    )
    if out_dir.exists():
        shutil.rmtree(out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)

    aapt2 = find_android_tool("aapt2")
    lines: list[str] = []
    for abi in ABIS:
        source = source_dir / GRADLE_APK_SOURCES[abi]
        if not source.is_file():
            fail(f"缺少构建产物：{source}")
        target = out_dir / f"legado-{version}-core-{abi}.apk"
        shutil.copy2(source, target)
        if aapt2 is not None:
            result = run_tool(aapt2, ["dump", "badging", str(target)])
            match = re.search(
                r"package: name='([^']+)' versionCode='([^']+)' versionName='([^']+)'",
                result.stdout,
            )
            if result.returncode != 0 or match is None:
                fail(f"aapt2 解析失败：{target.name}")
            package, version_code, version_name = match.groups()
            if package != EXPECTED_PACKAGE or version_name != version:
                fail(
                    f"{target.name} 版本不符：package={package} "
                    f"versionName={version_name}，期望 {EXPECTED_PACKAGE} / {version}"
                )
            print(f"  {target.name}  versionCode={version_code}")
        digest = hashlib.sha256(target.read_bytes()).hexdigest()
        lines.append(f"{digest}  {target.name}")

    (out_dir / "SHA256SUMS.txt").write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(f"已输出到：{out_dir}")
    for line in lines:
        print(f"  {line}")
    return 0


def http_request(
    url: str,
    token: str | None,
    method: str = "GET",
    payload: dict | None = None,
) -> tuple[int, dict | list | str]:
    headers = {
        "Accept": "application/vnd.github+json",
        "X-GitHub-Api-Version": "2026-03-10",
        "User-Agent": "fork-tools",
    }
    if token:
        headers["Authorization"] = f"Bearer {token}"
    data = None
    if payload is not None:
        data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        headers["Content-Type"] = "application/json; charset=utf-8"
    request = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            body = response.read().decode("utf-8")
            return response.status, json.loads(body) if body else {}
    except urllib.error.HTTPError as error:
        body = error.read().decode("utf-8", errors="replace")
        try:
            parsed = json.loads(body)
        except json.JSONDecodeError:
            parsed = body
        return error.code, parsed


def build_manifest(release: dict, tag: str) -> tuple[dict, list[str]]:
    failures: list[str] = []
    if release.get("tag_name") != tag:
        failures.append(f"Release tag 不匹配：{release.get('tag_name')!r} != {tag!r}")
    if release.get("prerelease") is not False:
        failures.append("Release 必须是正式版（prerelease=false）")
    assets = release.get("assets") or []
    if not assets:
        failures.append("Release 没有资产")
    manifest_assets = []
    for asset in assets:
        name = asset.get("name", "")
        if not re.fullmatch(rf"legado-{re.escape(tag)}-core-(arm64-v8a|armeabi-v7a|universal)\.apk", name):
            failures.append(f"资产命名不符合 legado-{tag}-core-<abi>.apk：{name}")
        if asset.get("content_type") != ANDROID_APK_MIME:
            failures.append(f"资产 content_type 不是 Android 安装包：{name}")
        if asset.get("state") != "uploaded":
            failures.append(f"资产状态不是 uploaded：{name}")
        url = asset.get("browser_download_url", "")
        if not url.startswith(f"https://github.com/{FORK_REPO}/releases/download/"):
            failures.append(f"资产下载地址未指向本 Fork：{url}")
        manifest_assets.append(
            {
                "browser_download_url": url,
                "content_type": asset.get("content_type"),
                "created_at": asset.get("created_at"),
                "download_count": 0,
                "id": asset.get("id"),
                "name": name,
                "state": asset.get("state"),
                "url": asset.get("url"),
            }
        )
    manifest = {
        "tag_name": release.get("tag_name"),
        "name": release.get("name"),
        "body": release.get("body") or "",
        "prerelease": release.get("prerelease"),
        "created_at": release.get("created_at"),
        "assets": manifest_assets,
    }
    return manifest, failures


def command_sync_manifest(args: argparse.Namespace) -> int:
    token = os.environ.get(args.token_env) or os.environ.get("GITHUB_TOKEN")
    tag = args.tag
    print(f"== 生成更新清单：{tag} ==")
    status, release = http_request(
        f"https://api.github.com/repos/{FORK_REPO}/releases/tags/{tag}",
        token,
    )
    if status != 200 or not isinstance(release, dict):
        fail(f"获取 Release 失败（HTTP {status}）：{release}")

    manifest, failures = build_manifest(release, tag)
    if failures:
        for item in failures:
            print(f"[FAIL] {item}")
        return 1

    content = json.dumps(manifest, ensure_ascii=False, indent=2) + "\n"
    if args.out:
        out_path = Path(args.out).resolve()
        out_path.parent.mkdir(parents=True, exist_ok=True)
        out_path.write_text(content, encoding="utf-8")
        print(f"清单已写入：{out_path}")
    print(f"  tag={manifest['tag_name']} assets={len(manifest['assets'])}")
    for asset in manifest["assets"]:
        print(f"  - {asset['name']} ({asset['content_type']})")

    if not args.apply:
        print("未提交（dry-run）；确认无误后加 --apply 写入 update-manifests 分支")
        return 0

    if not token:
        fail(f"缺少 GitHub token，请设置环境变量 {args.token_env} 或 GITHUB_TOKEN")

    contents_url = f"https://api.github.com/repos/{FORK_REPO}/contents/official.json"
    status, existing = http_request(contents_url + f"?ref={MANIFEST_BRANCH}", token)
    sha = existing.get("sha") if status == 200 and isinstance(existing, dict) else None
    if status not in (200, 404):
        fail(f"读取现有 official.json 失败（HTTP {status}）：{existing}")
    payload = {
        "message": f"Update official manifest for {tag}",
        "content": base64.b64encode(content.encode("utf-8")).decode("ascii"),
        "branch": MANIFEST_BRANCH,
    }
    if sha:
        payload["sha"] = sha
    status, result = http_request(contents_url, token, method="PUT", payload=payload)
    if status not in (200, 201):
        fail(f"写入 official.json 失败（HTTP {status}）：{result}")
    commit = (result.get("commit") or {}).get("sha", "")[:8] if isinstance(result, dict) else ""
    print(f"official.json 已更新，commit={commit}")

    if args.delete_beta:
        beta_url = f"https://api.github.com/repos/{FORK_REPO}/contents/beta.json"
        status, beta = http_request(beta_url + f"?ref={MANIFEST_BRANCH}", token)
        if status == 200 and isinstance(beta, dict):
            status, result = http_request(
                beta_url,
                token,
                method="DELETE",
                payload={
                    "message": "Remove inherited upstream beta manifest from fork",
                    "sha": beta.get("sha"),
                    "branch": MANIFEST_BRANCH,
                },
            )
            if status not in (200, 204):
                fail(f"删除 beta.json 失败（HTTP {status}）：{result}")
            print("已删除继承的 beta.json")
        else:
            print("beta.json 不存在，无需删除")
    return 0


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description="维护 Fork 仓库的本地工具")
    sub = parser.add_subparsers(dest="command", required=True)

    check = sub.add_parser("check", help="校验 Fork 不变量")
    check.add_argument(
        "--require-manifest",
        action="store_true",
        help="缺少 update-manifests 分支时直接失败（CI 使用）",
    )
    check.set_defaults(func=command_check)

    verify = sub.add_parser("verify-apk", help="校验 release APK")
    verify.add_argument("--apk", required=True)
    verify.add_argument("--expect-version")
    verify.add_argument("--expect-code", type=int)
    verify.set_defaults(func=command_verify_apk)

    prepare = sub.add_parser("prepare-assets", help="整理发布资产并生成 SHA256SUMS.txt")
    prepare.add_argument("--version", required=True, help="例如 3.26.36-custom")
    prepare.add_argument(
        "--source-dir",
        default=str(REPO_ROOT / "app/build/outputs/apk/appCore/release"),
    )
    prepare.add_argument("--out-dir")
    prepare.set_defaults(func=command_prepare_assets)

    sync = sub.add_parser("sync-manifest", help="从 Release 生成/提交 official.json")
    sync.add_argument("--tag", required=True)
    sync.add_argument("--apply", action="store_true", help="真正写入 update-manifests 分支")
    sync.add_argument("--delete-beta", action="store_true", help="删除继承的 beta.json")
    sync.add_argument("--token-env", default="GH_TOKEN")
    sync.add_argument("--out")
    sync.set_defaults(func=command_sync_manifest)
    return parser


def main() -> int:
    parser = build_parser()
    args = parser.parse_args()
    return args.func(args)


if __name__ == "__main__":
    raise SystemExit(main())
