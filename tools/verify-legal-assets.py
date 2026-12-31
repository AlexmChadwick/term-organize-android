"""Check the release APK and app bundle against the legal assets tested in Settings."""
# Copyright (C) 2026 Term Organize contributors.
# SPDX-License-Identifier: AGPL-3.0-only

import sys
from pathlib import Path
from zipfile import ZipFile


assets = Path("app/src/main/assets/legal")
outputs = Path(sys.argv[1]) if len(sys.argv) > 1 else Path("app/build/outputs")
required = {
    "LICENSE.txt", "APACHE-2.0.txt", "MPL-2.0.txt", "PRIVACY.txt", "THIRD_PARTY_NOTICES.txt",
    "SLF4J.txt", "PROTOBUF.txt", "PROTOBUF-4.28.2.txt", "PUBLIC_SUFFIX_LIST.txt",
}
for name in required:
    if not (assets / name).read_bytes():
        raise SystemExit(f"Empty legal asset: {name}")
packages = {
    "apk/release/app-release.apk": "assets/legal/",
    "bundle/release/app-release.aab": "base/assets/legal/",
}
for package, prefix in packages.items():
    with ZipFile(outputs / package) as archive:
        for asset in sorted(assets.iterdir()):
            name = asset.name
            entry = prefix + name
            if entry not in archive.namelist() or archive.read(entry) != asset.read_bytes():
                raise SystemExit(f"{package} has a missing or altered {entry}")
            print(f"{package} includes the complete {name}")
