# Copyright (C) 2026 Term Organize contributors.
# SPDX-License-Identifier: AGPL-3.0-only

from pathlib import Path

rows = Path("PARITY.md").read_text(encoding="utf-8").splitlines()
course, = [row for row in rows if row.startswith("| Course page:")]
status = course.split("|")[3].strip()
assert status.startswith("Partial."), "The course page still lacks degree plan features"
exceptions = status.partition("Android omits ")[2].split(".")[0]
for feature in (
    "completed marks",
    "equivalence question",
    "prerequisite status line",
    '"Based on your degree plan" link',
):
    assert feature in exceptions, f"Missing course page exception in PARITY.md: {feature}"
print("Course page parity exceptions verified")
