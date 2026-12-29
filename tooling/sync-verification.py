"""Render the same generated native evidence block into README and homepage.
Outputs must be new paths, so a reviewed public file is never overwritten.
"""
import argparse
import html
import json
from pathlib import Path

START = "<!-- TTP_NATIVE_EVIDENCE_START -->"
END = "<!-- TTP_NATIVE_EVIDENCE_END -->"

def render(text, body):
    if text.count(START) != 1 or text.count(END) != 1:
        raise ValueError("Expected exactly one evidence block")
    head, remainder = text.split(START)
    _, tail = remainder.split(END)
    return head + START + body + END + tail

def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--evidence", type=Path, required=True)
    p.add_argument("--readme", type=Path, required=True)
    p.add_argument("--homepage", type=Path, required=True)
    p.add_argument("--new-readme", type=Path, required=True)
    p.add_argument("--new-homepage", type=Path, required=True)
    a = p.parse_args()
    e = json.loads(a.evidence.read_text(encoding="utf-8"))
    if e.get("schema") != "testthispuppy-native-self-test/v1":
        raise ValueError("Unknown evidence schema")
    s = e["publicSummary"]
    md = "\n**Latest native self-test.** " + s + " See the [generated evidence record](docs/verification-latest.json). This is a developer-controlled self-test, not an independent third-party evaluation.\n"
    web = html.escape(s) + " Selected self-test only, not independent certification or complete coverage."
    for inp, out, body in ((a.readme, a.new_readme, md), (a.homepage, a.new_homepage, web)):
        with out.open("x", encoding="utf-8", newline="\n") as f:
            f.write(render(inp.read_text(encoding="utf-8"), body))

if __name__ == "__main__":
    main()