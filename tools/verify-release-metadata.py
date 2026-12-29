"""Check the en-US Play draft against the release built by Gradle."""
# Copyright (C) 2026 Term Organize contributors.
# SPDX-License-Identifier: AGPL-3.0-only

from pathlib import Path
import re

root = Path(__file__).resolve().parents[1]
gradle = (root / "app/build.gradle.kts").read_text()
code = re.search(r"^\s*versionCode = (\d+)$", gradle, re.MULTILINE)[1]
name = re.search(r'^\s*versionName = "([^"]+)"$', gradle, re.MULTILINE)[1]
store = root / "fastlane/metadata/android/en-US"
notes = f"changelogs/{code}.txt"
for file, limit in {
    "title.txt": 30,
    "short_description.txt": 80,
    "full_description.txt": 4000,
    notes: 500,
}.items():
    text = (store / file).read_text(encoding="utf-8").strip()
    if not 0 < len(text) <= limit:
        raise SystemExit(f"{file} must contain 1 to {limit} characters")
    if "unofficial" not in text.lower() or (
        file != "title.txt" and "not affiliated with Northeastern University or Sandbox" not in text
    ):
        raise SystemExit(f"{file} needs the unofficial app disclaimer")
    if file == notes and name not in text:
        raise SystemExit(f"{file} must describe {name}")
    if file == "full_description.txt":
        # Claims the Android UI cannot back: there is no section-pin control and no
        # blocked-time editor, only the "Describe the week" text shortcuts.
        for claim in ("pin a section", "block out time"):
            if claim in text.lower():
                raise SystemExit(f"{file} advertises '{claim}', which the app has no control for")
    print(f"{file} {len(text)}/{limit}")
