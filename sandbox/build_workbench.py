"""Compile locally and build a Java workbench image without sharing the source checkout."""
import argparse
import os
from pathlib import Path
import shutil
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parent.parent

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--tag", default="testthispuppy-workbench:local")
    options = parser.parse_args()
    maven = "mvn.cmd" if os.name == "nt" else "mvn"
    with tempfile.TemporaryDirectory(prefix="ttp-workbench-") as folder:
        stage = Path(folder)
        subprocess.run([maven, "-q", "-B", "-f", str(ROOT / "puppy/pom.xml"), "-DskipTests", "package",
                        "dependency:copy-dependencies", "-DincludeScope=runtime",
                        "-DoutputDirectory=" + str(stage / "lib")], cwd=ROOT, check=True)
        shutil.copytree(ROOT / "puppy/target/classes", stage / "classes")
        shutil.copy2(ROOT / "sandbox/Workbench.Dockerfile", stage / "Dockerfile")
        subprocess.run(["docker", "build", "--network", "none", "--tag", options.tag, str(stage)], check=True)

if __name__ == "__main__":
    main()
