#!/usr/bin/env python3
"""Lists the third-party code that both apps ship, with its licences (8.6, D55).

  scripts/licences.py          writes macApp/BackLog/Resources/Licences.json,
                               which the Mac's Settings shows, and
                               THIRD_PARTY_NOTICES.md
  scripts/licences.py --check  writes nothing, and exits 1 if either is out of
                               date (scripts/release.sh runs this)

Run it after changing a dependency. Android's own list is made by its build
(aboutLibraries and GoogleNotices in androidApp/build.gradle.kts); this reads
the release build's. It stops at a library whose licence it doesn't know, so
that somebody looks at it.
"""
import json
import os
import re
import subprocess
import sys
import urllib.request
import xml.etree.ElementTree as ET
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
MAC_LIST = ROOT / "macApp/BackLog/Resources/Licences.json"
NOTICES = ROOT / "THIRD_PARTY_NOTICES.md"
ANDROID_BUILD = ROOT / "androidApp/build/generated"
TEXTS = ROOT / "androidApp/licences/licenses"
GRADLE_CACHE = Path.home() / ".gradle/caches/modules-2/files-2.1"

# Licence files of the Swift packages in macApp/project.yml.
SWIFT_LICENCES = {
    "MarkdownUI": ("MIT License", "LICENSE"),
    "NetworkImage": ("MIT License", "LICENSE"),
    "KeyboardShortcuts": ("MIT License", "license"),
    "swift-cmark": ("BSD 2-Clause License and others", "COPYING"),
}
# Terms that are only published online, with no text to include.
LINK_ONLY = {"ML Kit Terms of Service", "Android Software Development Kit License"}


def fail(message):
    sys.exit(f"licences: {message}")


def gradle(*args):
    env = dict(os.environ)
    env.setdefault("JAVA_HOME", "/Applications/Android Studio.app/Contents/jbr/Contents/Home")
    env.setdefault("ANDROID_HOME", str(Path.home() / "Library/Android/sdk"))
    run = subprocess.run(["./gradlew", "--console=plain", "-q", *args], cwd=ROOT, env=env, capture_output=True, text=True)
    if run.returncode:
        fail(f"gradlew {' '.join(args)} failed:\n{run.stderr}")
    return run.stdout


def fetch(url):
    with urllib.request.urlopen(url, timeout=30) as response:
        return response.read().decode()


def text_of(name):
    return json.loads((TEXTS / name).read_text())


# The Mac

def pom(group, artifact, version):
    cached = list((GRADLE_CACHE / group / artifact / version).glob("*/*.pom"))
    if cached:
        return cached[0].read_text()
    return fetch(f"https://repo1.maven.org/maven2/{group.replace('.', '/')}/{artifact}/{version}/{artifact}-{version}.pom")


def kotlin_library(module):
    group, artifact, version = module
    root = ET.fromstring(re.sub(r'\sxmlns="[^"]+"', "", pom(*module), count=1))
    names = [e.text or "" for e in root.findall("licenses/license/name")]
    if not names or not all("apache" in n.lower() and "2.0" in n for n in names):
        fail(f"{group}:{artifact} {version} isn't under Apache 2.0 alone, but {names}. Add its text.")
    return {
        "name": f"{group}:{artifact}",
        "version": version,
        "website": (root.findtext("url") or "").strip() or None,
        "licences": ["Apache-2.0"] + (["kotlin-notice"] if artifact == "kotlin-stdlib" else []),
    }


def mac_list(dependencies):
    modules = set()
    for line in dependencies.splitlines():
        m = re.search(r"--- ([\w.\-]+):([\w.\-]+):(\S+)(?: -> (\S+))?", line)
        # The per-target artifact is the same library again.
        if m and not m[2].endswith("-macosarm64") and not (m[4] or m[3]).startswith("{"):
            modules.add((m[1], m[2], m[4] or m[3]))
    if not modules:
        fail("Gradle listed no libraries for the Mac's framework")
    with ThreadPoolExecutor(8) as pool:
        libraries = list(pool.map(kotlin_library, sorted(modules)))

    skie = re.search(r'^skie = "(.+)"', (ROOT / "gradle/libs.versions.toml").read_text(), re.M)[1]
    libraries.append({"name": "SKIE", "version": skie, "website": "https://skie.touchlab.co", "licences": ["Apache-2.0"]})

    licences = {}
    for file in ("apache-2.0.json", "kotlin-notice.json"):
        licence = text_of(file)
        licences[licence["hash"]] = {"name": licence["name"], "url": licence["url"], "text": licence["content"]}

    project = (ROOT / "macApp/project.yml").read_text()
    packages = re.findall(r"^  ([\w-]+):\n    url: https://github\.com/(\S+)\n    exactVersion: (\S+)", project, re.M)
    if {name for name, _, _ in packages} != set(SWIFT_LICENCES):
        fail("the packages in macApp/project.yml have changed: update SWIFT_LICENCES")
    for name, repository, version in packages:
        licence, file = SWIFT_LICENCES[name]
        licences[name] = {
            "name": licence,
            "url": f"https://github.com/{repository}/blob/{version}/{file}",
            "text": fetch(f"https://raw.githubusercontent.com/{repository}/{version}/{file}").strip("\n"),
        }
        libraries.append({"name": name, "version": version, "website": f"https://github.com/{repository}", "licences": [name]})
    libraries.sort(key=lambda library: library["name"].lower())
    return {"libraries": libraries, "licences": licences}


# Android, as its build lists it, in the Mac list's shape

def android_list(path):
    raw = json.loads(path.read_text())
    licences = {
        key: {"name": value["name"], "url": value.get("url"), "text": value.get("content") or None}
        for key, value in raw["licenses"].items()
    }
    libraries = []
    for library in raw["libraries"]:
        own = library["licenses"]
        # As the app does (Licences.kt): a text of ours beats the POM's bare licence.
        own = [key for key in own if licences[key]["text"]] or own
        if not own or any(not licences[k]["text"] and licences[k]["name"] not in LINK_ONLY for k in own):
            fail(f"{library['uniqueId']} has no licence text: {[licences[k]['name'] for k in own]}. Add one to androidApp/licences.")
        libraries.append({
            "name": library["uniqueId"], "version": library.get("artifactVersion"),
            "website": library.get("website"), "licences": own,
        })
    return {"libraries": sorted(libraries, key=lambda library: library["name"].lower()), "licences": licences}


# THIRD_PARTY_NOTICES.md

def notices(mac, android, google):
    out = [
        "# Third-party notices",
        "",
        "BackLog itself is under the [MIT License](LICENSE). Its apps include the code listed here, under its own licences.",
        "Both apps show this list in Settings › Open-source licences.",
        "",
        "Written by `scripts/licences.py`. Don't edit it by hand.",
    ]
    texts = {}
    for title, listed in (("Mac app", mac), ("Android app", android)):
        out += ["", f"## {title}", "", "| Library | Version | Licence |", "| --- | --- | --- |"]
        for library in listed["libraries"]:
            links = []
            for key in library["licences"]:
                licence = listed["licences"][key]
                if licence["text"]:
                    texts.setdefault(key, licence)
                    links.append(f"[{licence['name']}](#{anchor(key)})")
                else:
                    links.append(f"[{licence['name']}]({licence['url']})")
            name = f"[{library['name']}]({library['website']})" if library["website"] else library["name"]
            out.append(f"| {name} | {library['version'] or ''} | {', '.join(links)} |")
    out += [
        "", "### Inside Google's libraries", "",
        "Google's Play services and ML Kit libraries include this code. The Android app has each one's licence in full, "
        "in Settings › Open-source licences.", "",
        ", ".join(library["name"].removeprefix("google-notice:") for library in google["libraries"]) + ".",
        "", "## Licence texts",
    ]
    for key in sorted(texts, key=str.lower):
        out += ["", f'<a id="{anchor(key)}"></a>', "", f"### {texts[key]['name']} ({key})", "",
                "```text", texts[key]["text"].replace("\r\n", "\n"), "```"]
    return "\n".join(out) + "\n"


def anchor(key):
    return "licence-" + re.sub(r"[^a-z0-9]+", "-", key.lower()).strip("-")


def main():
    if sys.argv[1:] not in ([], ["--check"]):
        sys.exit(__doc__)
    gradle(":androidApp:prepareLibraryDefinitionsRelease", ":androidApp:gatherReleaseGoogleNotices")
    mac = mac_list(gradle(":shared:dependencies", "--configuration", "macosArm64CompileKlibraries"))
    android = android_list(ANDROID_BUILD / "aboutLibraries/release/res/raw/aboutlibraries.json")
    google = android_list(ANDROID_BUILD / "res/gatherReleaseGoogleNotices/raw/google_notices.json")
    made = {
        MAC_LIST: json.dumps(mac, indent=1, ensure_ascii=False) + "\n",
        NOTICES: notices(mac, android, google),
    }
    if sys.argv[1:]:
        old = [str(p.relative_to(ROOT)) for p, text in made.items() if not p.exists() or p.read_text() != text]
        if old:
            fail(f"out of date: {', '.join(old)}. Run scripts/licences.py and commit the result.")
        print("licences: up to date")
        return
    for path, text in made.items():
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text)
        print(f"wrote {path.relative_to(ROOT)}")
    print(f"Mac {len(mac['libraries'])}, Android {len(android['libraries'])}, inside Google's {len(google['libraries'])}")


main()
