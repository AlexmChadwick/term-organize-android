# Copyright (C) 2026 Term Organize contributors.
# SPDX-License-Identifier: AGPL-3.0-only

import argparse
from pathlib import Path
from xml.etree import ElementTree


def verify(directory, name=None):
    passed = 0
    for report in directory.rglob("TEST-*.xml"):
        for suite in ElementTree.parse(report).iter("testsuite"):
            if int(suite.get("tests", 0)) < 1:
                continue
            if any(int(suite.get(key, 0)) for key in ("failures", "errors")):
                raise ValueError(f"Failed suite in {report}")
            for case in suite.findall("testcase"):
                if name and case.get("name") != name:
                    continue
                if case.find("skipped") is not None and not name:
                    continue
                if any(case.find(tag) is not None for tag in ("skipped", "failure", "error")):
                    raise ValueError(f"{case.get('name')} did not pass in {report}")
                passed += 1
    if not passed:
        raise ValueError(f"No passing {name or 'test case'} in {directory}")
    print(f"{directory}: {passed} passing {name or 'test cases'}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Require passing Gradle JUnit results.")
    parser.add_argument("directory", type=Path)
    parser.add_argument("name", nargs="?")
    args = parser.parse_args()
    verify(args.directory, args.name)
