import os
import pathlib
import shutil
import subprocess
import zipfile

REPO = pathlib.Path(__file__).resolve().parent
SRC_JAVA = REPO / "src" / "main" / "java"
SRC_RES = REPO / "src" / "main" / "resources"
BUILD_CLS = REPO / "build" / "classes"
DIST_DIR = REPO / "dist"
OUT_JAR = DIST_DIR / "voxymap-neoforge-1.21.1-1.0.0.jar"

PROFILE_MODS = pathlib.Path(os.environ.get(
    "VOXYMAP_MODS_DIR",
    r"E:\EarthWorldMC\profiles\NeoForge-Create-WorldGen-1.21.1 (1)\mods"
))
META_LIBS = pathlib.Path(os.environ.get(
    "VOXYMAP_META_LIBS",
    r"E:\EarthWorldMC\meta\libraries"
))

javac_candidates = [
    pathlib.Path(os.environ.get("JAVAC", "")) if os.environ.get("JAVAC") else None,
    pathlib.Path(r"C:\Program Files\Pylo\MCreator\jdk\bin\javac.exe"),
]
javac = next((str(p) for p in javac_candidates if p and p.exists()), shutil.which("javac"))
assert javac, "Could not locate JDK 21 javac"
print("Using javac:", javac)

vsg_jar = next(PROFILE_MODS.glob("Voxy SeedGen*.jar"))
lss_jar = next(PROFILE_MODS.glob("lod-server-support*.jar"))
mc_srg_jar = META_LIBS / r"net\minecraft\client\1.21.1-20240808.144430\client-1.21.1-20240808.144430-srg.jar"

cp_entries = [
    str(META_LIBS / r"net\neoforged\neoforge\21.1.259\neoforge-21.1.259-client.jar"),
    str(mc_srg_jar),
    str(META_LIBS / r"net\neoforged\neoforge\21.1.259\neoforge-21.1.259-universal.jar"),
    str(vsg_jar),
    str(lss_jar),
]
for lib_jar in sorted(META_LIBS.rglob("*.jar"), reverse=True):
    if "natives-" in lib_jar.name:
        continue
    cp_entries.append(str(lib_jar))
cp = os.pathsep.join(cp_entries)

if BUILD_CLS.exists():
    shutil.rmtree(BUILD_CLS)
BUILD_CLS.mkdir(parents=True, exist_ok=True)
DIST_DIR.mkdir(parents=True, exist_ok=True)

java_files = [str(p) for p in sorted(SRC_JAVA.rglob("*.java"))]
print(f"Compiling {len(java_files)} Java source files...")
res = subprocess.run([javac, "--release", "21", "-proc:none", "-cp", cp, "-d", str(BUILD_CLS)] + java_files, capture_output=True, text=True)
if res.returncode != 0:
    print("STDOUT:", res.stdout)
    print("STDERR:", res.stderr)
    raise SystemExit(res.returncode)
print("javac succeeded cleanly!")

tmp_jar = OUT_JAR.with_suffix(".jar.tmp")
with zipfile.ZipFile(tmp_jar, "w", compression=zipfile.ZIP_DEFLATED) as zf:
    for root in (BUILD_CLS, SRC_RES):
        for p in sorted(root.rglob("*")):
            if p.is_file():
                zf.write(p, p.relative_to(root).as_posix())

with zipfile.ZipFile(tmp_jar, "r") as zf:
    assert zf.testzip() is None, "testzip failed on compiled jar!"
    names = zf.namelist()
    assert "icon.png" in names, "icon.png missing from jar!"
    assert "META-INF/neoforge.mods.toml" in names, "neoforge.mods.toml missing from jar!"
    assert "voxymap.mixins.json" in names, "voxymap.mixins.json missing from jar!"

os.replace(tmp_jar, OUT_JAR)
print(f"Built {OUT_JAR} ({OUT_JAR.stat().st_size} bytes)")
