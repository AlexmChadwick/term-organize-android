"""Check the release APK and app bundle against the legal assets tested in Settings."""
# Copyright (C) 2026 Term Organize contributors.
# SPDX-License-Identifier: AGPL-3.0-only

from pathlib import Path
from zipfile import ZipFile


assets = Path("app/src/main/assets/legal")
packages = {
    "apk/release/app-release.apk": "assets/legal/",
    "bundle/release/app-release.aab": "base/assets/legal/",
}
for package, prefix in packages.items():
    with ZipFile(Path("app/build/outputs") / package) as archive:
        for name in (
            "LICENSE.txt", "APACHE-2.0.txt", "SLF4J.txt",
            "PROTOBUF.txt", "PROTOBUF-4.28.2.txt", "PUBLIC_SUFFIX_LIST.txt",
        ):
            entry = prefix + name
            if entry not in archive.namelist() or archive.read(entry) != (assets / name).read_bytes():
                raise SystemExit(f"{package} has a missing or altered {entry}")
            print(f"{package} includes the complete {name}")
