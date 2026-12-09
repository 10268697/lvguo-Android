#!/usr/bin/env python3
"""生成手机版软件更新清单 version.json（供 App 检查更新使用）。

字段与 hosts/android-mobile 的 UpdateInfo 对齐。下载地址为本项目分发渠道 APK 直链，
必须带 ，否则 403。每次发布新 APK 都要用本脚本刷新清单。

用法：
  python gen_version_json.py \
      --apk C:/.../dist/lvguo-mobile.apk \
      --version-name 3.1.17-mobile --version-code 3110 \
      --notes "关于页改单栏、软件更新改从分发渠道、清理TV残留" \
      --out C:/.../download-site/version.json
"""

import argparse
import hashlib
import json
from pathlib import Path

BASE_URL = "https://github.com/10268697/lvguo-Android/releases/latest/download"
SHARECODE = "latest"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--apk", required=True)
    ap.add_argument("--version-name", required=True)
    ap.add_argument("--version-code", type=int, required=True)
    ap.add_argument("--notes", default="")
    ap.add_argument("--out", required=True)
    ap.add_argument("--url", default="", help="自定义 APK 下载地址；留空则使用分发渠道直链（本地发布流程）")
    args = ap.parse_args()

    apk = Path(args.apk)
    if not apk.is_file():
        raise SystemExit(f"APK 不存在: {apk}")
    data = apk.read_bytes()
    sha256 = hashlib.sha256(data).hexdigest()
    size = len(data)

    apk_url = args.url or f"{BASE_URL}/lvguo-mobile.apk?={SHARECODE}"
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
