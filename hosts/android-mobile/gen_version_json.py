#!/usr/bin/env python3
"""生成手机版软件更新清单 version.json（供 App 检查更新使用）。

字段与 hosts/android-mobile 的 UpdateInfo 对齐。下载地址默认为本项目 GitHub Releases
最新版的 APK 直链；也可用 --url 显式指定（CI 打包时传带 tag 的精确直链）。

用法：
  python gen_version_json.py \
      --apk C:/.../dist/lvguo-mobile.apk \
      --version-name 3.2.0-mobile --version-code 3200 \
      --notes "更新说明" \
      --out C:/.../out/version.json
"""

import argparse
import hashlib
import json
from pathlib import Path

DEFAULT_RELEASE_URL = "https://github.com/10268697/lvguo-Android/releases/latest/download/lvguo-mobile.apk"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--apk", required=True)
    ap.add_argument("--version-name", required=True)
    ap.add_argument("--version-code", type=int, required=True)
    ap.add_argument("--notes", default="")
    ap.add_argument("--out", required=True)
    ap.add_argument("--url", default="", help="自定义 APK 下载地址；留空则使用 GitHub Releases 最新版直链")
    args = ap.parse_args()

    apk = Path(args.apk)
    if not apk.is_file():
        raise SystemExit(f"APK 不存在: {apk}")
    data = apk.read_bytes()
    sha256 = hashlib.sha256(data).hexdigest()
    size = len(data)

    apk_url = args.url or DEFAULT_RELEASE_URL
    info = {
        "update": True,
        "versionName": args.version_name,
        "versionCode": args.version_code,
        "url": apk_url,
        "sha256": sha256,
        "size": size,
        "notes": args.notes,
        "kind": "full",
    }
    out = Path(args.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(info, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"version.json 已生成: {out}")
    print(f"  version={args.version_name} ({args.version_code}) size={size} sha256={sha256}")


if __name__ == "__main__":
    main()
