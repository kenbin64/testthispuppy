"""Install only allowlisted tools to the local user cache or through Windows WinGet."""
import hashlib
import json
import os
from pathlib import Path, PurePosixPath
import platform
import re
import shutil
import stat
import subprocess
import tempfile
import tarfile
import urllib.error
from urllib.parse import urlparse
from urllib.request import HTTPRedirectHandler, Request, build_opener
from zipfile import ZipFile

MAX_ASSET = 650 * 1024 * 1024
ALLOWED = {"api.adoptium.net", "github.com", "release-assets.githubusercontent.com",
           "objects.githubusercontent.com", "api.github.com", "builds.dotnet.microsoft.com", "dotnetcli.blob.core.windows.net",
           "dotnetcli.azureedge.net", "nodejs.org", "go.dev", "dl.google.com"}
JAVA = {"17", "21", "25"}
DOTNET = {"8", "9", "10"}
PYTHON = {"3.11", "3.12", "3.13", "3.14"}

def cache():
    return Path(os.environ.get("TTP_LINT_CACHE", Path.home()/".testthispuppy"/"lint")).expanduser()

def require(ok, message):
    if not ok:
        raise ValueError(message)

def trusted(url):
    p = urlparse(url)
    return p.scheme == "https" and p.hostname in ALLOWED and not p.username and not p.password

class Redirects(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        require(trusted(newurl), "Vendor download redirected outside allowlisted official hosts.")
        return super().redirect_request(req, fp, code, msg, headers, newurl)

def fetch(url):
    require(trusted(url), "Unapproved runtime download host.")
    return build_opener(Redirects()).open(Request(url, headers={"User-Agent":"TestThisPuppy-Local-Lint/1.0"}), timeout=60)

def metadata(url):
    with fetch(url) as data:
        raw = data.read(16*1024*1024+1)
    require(len(raw) <= 16*1024*1024, "Vendor metadata exceeded the size limit.")
    return raw

def arch():
    machine = platform.machine().lower()
    require(machine in {"amd64","x86_64","arm64","aarch64"}, "Portable installs support Windows x64 and arm64.")
    return "arm64" if machine in {"arm64","aarch64"} else "x64"

def package(language, desired):
    cpu = arch()
    if language=="go":
        releases=json.loads(metadata("https://go.dev/dl/?mode=json&include=all"))
        versions=[r for r in releases if r.get("stable") and (desired=="auto" or re.fullmatch(r"go"+re.escape(desired)+r"(?:\.\d+)?",r["version"]))]
        files=[(r["version"],f) for r in versions for f in r["files"] if f["os"]=="windows" and f["arch"]==("amd64" if cpu=="x64" else cpu) and f["kind"]=="archive"]
        require(bool(files),"No stable Go archive matching this version is published for Windows.")
        version,item=files[0]; major=".".join(version[2:].split(".")[:2])
        return "https://go.dev/dl/"+item["filename"],"sha256",item["sha256"],"go.exe","go-"+major
    if language == "python":
        version = "3.14" if desired=="auto" else desired
        require(version in PYTHON,"Choose a supported Python version.")
        target = "aarch64" if cpu=="arm64" else "x86_64"
        released=json.loads(metadata("https://api.github.com/repos/astral-sh/python-build-standalone/releases/latest"))
        pattern=re.compile(r"cpython-"+re.escape(version)+r"\.\d+\+\d+-"+target+r"-pc-windows-msvc-install_only\.tar\.gz")
        selected=[f for f in released.get("assets",[]) if pattern.fullmatch(f.get("name","")) and str(f.get("digest","")).startswith("sha256:")]
        require(bool(selected),"No checksum-published standalone Python was found; install CPython and set TTP_PYTHON_BIN.")
        item=selected[0]
        return item["browser_download_url"],"sha256",item["digest"].split(":",1)[1],"python.exe","python-"+version
    if language == "java":
        major = "21" if desired == "auto" else desired
        require(major in JAVA, "Choose a supported Java release.")
        cpu = "aarch64" if cpu == "arm64" else cpu
        url = f"https://api.adoptium.net/v3/assets/latest/{major}/hotspot?architecture={cpu}&image_type=jdk&os=windows&vendor=eclipse"
        assets = json.loads(metadata(url))
        require(bool(assets), "No Temurin Windows JDK was available for this architecture.")
        item = assets[0]["binary"]["package"]
        return item["link"], "sha256", item["checksum"], "javac.exe", "java-"+major
    if language == "csharp":
        major = "10" if desired == "auto" else desired
        require(major in DOTNET, "Choose a supported .NET SDK.")
        data = json.loads(metadata(f"https://builds.dotnet.microsoft.com/dotnet/release-metadata/{major}.0/releases.json"))
        files = [f for release in data["releases"] for sdk in release.get("sdks",[release.get("sdk",{})])
                 if sdk.get("version")==data["latest-sdk"] for f in sdk.get("files",[])
                 if f.get("rid")==f"win-{cpu}" and f["url"].endswith(".zip")]
        require(bool(files), "No matching Windows .NET SDK ZIP was published.")
        item = files[0]
        return item["url"], "sha512", item["hash"], "dotnet.exe", "dotnet-"+major
    require(language in {"javascript","typescript","jsx","tsx","html","css","scss","less"}, "No portable runtime is defined for this language.")
    releases = json.loads(metadata("https://nodejs.org/dist/index.json"))
    matches = [v["version"] for v in releases if v.get("lts") and f"win-{cpu}-zip" in v.get("files",[])]
    require(bool(matches) and re.fullmatch(r"v\d+\.\d+\.\d+",matches[0]), "No Windows Node.js LTS ZIP was published.")
    version = matches[0]
    file = f"node-{version}-win-{cpu}.zip"
    base = "https://nodejs.org/dist/"+version+"/"
    sums = metadata(base+"SHASUMS256.txt").decode()
    hashes = [line.split()[0] for line in sums.splitlines() if line.split()[-1:] == [file]]
    require(len(hashes)==1, "Missing official Node.js archive checksum.")
    return base+file, "sha256", hashes[0], "node.exe", "node-lts"

def safe_path(name):
    path=PurePosixPath(name)
    require(not path.is_absolute() and ".." not in path.parts and "\\" not in name
            and all(":" not in p and not p.endswith((" ",".")) and not re.fullmatch(
                    r"(?i)(?:con|prn|aux|nul|com[1-9]|lpt[1-9])(?:\..*)?",p) for p in path.parts),
            "Archive contained an unsafe filename.")
    return path

def extract(archive, root):
    if not archive.is_file():
        raise ValueError("Runtime archive was not written.")
    if not __import__("zipfile").is_zipfile(archive):
        with tarfile.open(archive,"r:gz") as handle:
            total=0
            for member in handle:
                path=safe_path(member.name)
                require(member.isdir() or member.isreg(),"Runtime archive contained an unsupported entry.")
                dest=root.joinpath(*path.parts)
                total+=member.size
                require(total<=2*1024*1024*1024,"Archive exceeds expanded size limit.")
                if member.isdir():
                    dest.mkdir(parents=True,exist_ok=True)
                else:
                    dest.parent.mkdir(parents=True,exist_ok=True)
                    with handle.extractfile(member) as src,dest.open("xb") as dst:
                        shutil.copyfileobj(src,dst)
        return
    with ZipFile(archive) as handle:
        total = sum(x.file_size for x in handle.infolist())
        require(total <= 2*1024*1024*1024, "Archive exceeds expanded size limit.")
        for member in handle.infolist():
            safe_path(member.filename)
            require(not stat.S_ISLNK(member.external_attr >> 16),"Archive contained a symbolic link.")
        handle.extractall(root)

def publish_runtime(language, executable):
    if language == "go":
        os.environ["TTP_GO_BIN"] = str(executable)
        os.environ["GOROOT"] = str(executable.parent.parent)
    elif language == "python":
        os.environ["TTP_PYTHON_BIN"] = str(executable)
    elif language == "java":
        os.environ["TTP_JAVAC_BIN"] = str(executable)
        os.environ["JAVA_HOME"] = str(executable.parent.parent)
    elif language == "csharp":
        os.environ["TTP_DOTNET_BIN"] = str(executable)
        os.environ["DOTNET_ROOT"] = str(executable.parent)
    else:
        os.environ["TTP_NODE_BIN"] = str(executable)
        os.environ["NODE_HOME"] = str(executable.parent)
        npm = executable.parent/"npm.cmd"
        if npm.is_file():
            os.environ["TTP_NPM_BIN"] = str(npm)

def find_cached():
    runtimes = cache()/"runtimes"
    return sorted(runtimes.glob("*/receipt.json")) if runtimes.is_dir() else []

def cached_binaries(language, version="auto"):
    wanted = ("node-" if language in {"javascript","typescript","jsx","tsx","html","css","scss","less"}
              else "dotnet-" if language == "csharp" else "python-" if language == "python" else "go-" if language == "go" else "java-")
    for receipt in reversed(find_cached()):
        if not receipt.parent.name.startswith(wanted):
            continue
        if version != "auto" and wanted != "node-" and receipt.parent.name != wanted+version:
            continue
        try:
            value = json.loads(receipt.read_text(encoding="utf-8"))
            item = (receipt.parent/value["binary"]).resolve()
            if item.is_relative_to(receipt.parent.resolve()) and item.is_file():
                yield item
        except (OSError, ValueError, KeyError):
            continue

def portable_install(language, version):
    url, algorithm, expected, binary, key = package(language, version)
    require(re.fullmatch(r"[a-fA-F0-9]+",expected) and len(expected)==hashlib.new(algorithm).digest_size*2,
            "Publisher did not provide a valid checksum.")
    root = cache()/"runtimes"
    root.mkdir(parents=True,exist_ok=True)
    target=root/key
    if target.exists():
        candidates=list(cached_binaries(language,version))
        if candidates:
            publish_runtime(language,candidates[0])
            return "Reused the verified runtime already in the local cache."
        raise ValueError("Local runtime cache exists without a usable receipt; choose an installed runtime or repair that cache.")
    with tempfile.TemporaryDirectory(prefix="download-",dir=root) as work:
        work=Path(work)
        zipped=work/"asset.zip"
        digest=hashlib.new(algorithm)
        count=0
        with fetch(url) as src,zipped.open("wb") as dst:
            while (block:=src.read(1024*1024)):
                count+=len(block)
                require(count<=MAX_ASSET,"Archive exceeded download size limit.")
                digest.update(block)
                dst.write(block)
        require(digest.hexdigest().lower()==expected.lower(),"Official package checksum verification failed; nothing was installed.")
        stage=work/"stage"
        stage.mkdir()
        extract(zipped,stage)
        candidates=list(stage.rglob(binary))
        require(bool(candidates),"Archive did not contain the expected runtime.")
        exe=min(candidates,key=lambda p:len(p.parts)).relative_to(stage)
        (stage/"receipt.json").write_text(json.dumps({"binary":str(exe),"source":url,"digest":digest.hexdigest()}))
        stage.rename(target)
    publish_runtime(language,target/exe)
    return "Installed the checksum-verified vendor runtime in your local TestThisPuppy cache."

def install(language,version):
    require(os.name=="nt","Automatic runtimes are supported on Windows in this release. Install the selected runtime locally and set its environment variable.")
    return portable_install(language,version)
