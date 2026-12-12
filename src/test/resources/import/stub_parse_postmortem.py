"""Test-only stand-in for parse_postmortem.py. Standard library only; works on Python 3.9.

Behaviour is chosen by a marker inside word/document.xml of the uploaded .docx.
"""
import json
import os
import sys
import time
import zipfile

DEFAULT = {
    "incidentRef": "INC-STUB-001",
    "teamName": "IT",
    "businessImpact": {"service": "Payments", "description": "Stub impact"},
    "timeline": [{"timestamp": "02-03-2026 10:15", "description": "Alert fired"}],
    "layers": [{"name": "Build", "holes": [
        {"action": "Add test", "tribe": "Core", "storyId": "S-1", "productOwner": "PO"}]}],
}


def main():
    path = sys.argv[1]
    if not zipfile.is_zipfile(path):
        print(json.dumps({"error": "Not a Word document"}))
        return 0
    with zipfile.ZipFile(path) as z:
        text = z.read("word/document.xml").decode("utf-8")
    if "STUB_PARSER_ERROR" in text:
        print(json.dumps({"error": "No incident table found in /srv/secret/path.docx"}))
        return 0
    if "STUB_CRASH" in text:
        sys.stderr.write("x" * (256 * 1024))
        sys.stderr.flush()
        return 3
    if "STUB_SLEEP" in text:
        time.sleep(30)
        return 0
    if "STUB_GARBAGE" in text:
        print("not json")
        return 0
    if "STUB_FLOOD_STDOUT" in text:
        sys.stdout.write("x" * (6 * 1024 * 1024))
        sys.stdout.flush()
        return 0
    if "STUB_FLOOD_STDERR" in text:
        sys.stderr.write("x" * (8 * 1024 * 1024))
        sys.stderr.flush()
    print(json.dumps(DEFAULT))
    return 0


if __name__ == "__main__":
    sys.exit(main())
