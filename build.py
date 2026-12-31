import os
import shutil
import subprocess
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent
SDK = Path(os.environ.get("ANDROID_HOME", str(Path.home() / "AppData" / "Local" / "Android" / "Sdk")))
ANDROID_JAR = SDK / "platforms" / "android-35" / "android.jar"
BT = SDK / "build-tools" / "36.0.0"
KEYSTORE = Path(os.environ.get("KEYSTORE_PATH", str(ROOT.parent / "Daily-Plus-0.6" / "local-debug.p12")))
KEYSTORE_PASS = os.environ.get("KEYSTORE_PASS", "android")

BUILD = ROOT / "build"
CLS = BUILD / "classes"
DEX = BUILD / "dex"

def run(cmd):
    subprocess.check_call(cmd)

def main():
    if BUILD.exists():
        shutil.rmtree(BUILD)
    CLS.mkdir(parents=True)
    DEX.mkdir(parents=True)

    java_files = [str(p) for p in (ROOT / "src").rglob("*.java")]
    run(["javac", "-encoding", "UTF-8", "-source", "8", "-target", "8",
         "-cp", str(ANDROID_JAR), "-d", str(CLS)] + java_files)

    class_files = [str(p) for p in CLS.rglob("*.class")]
    d8 = str(BT / "d8.bat")
    run([d8, "--min-api", "26", "--lib", str(ANDROID_JAR), "--output", str(DEX)] + class_files)

    unsigned_apk = BUILD / "unsigned.apk"
    aapt = str(BT / "aapt.exe")
    run([aapt, "package", "-f", "-M", str(ROOT / "AndroidManifest.xml"),
         "-S", str(ROOT / "res"),
         "-I", str(ANDROID_JAR), "-F", str(unsigned_apk)])

    with zipfile.ZipFile(unsigned_apk, "a", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.write(DEX / "classes.dex", "classes.dex")

    aligned_apk = BUILD / "aligned.apk"
    run([str(BT / "zipalign.exe"), "-f", "4", str(unsigned_apk), str(aligned_apk)])

    out_apk = BUILD / "Linglong-Helper-1.7-debug.apk"
    run([str(BT / "apksigner.bat"), "sign",
         "--ks", str(KEYSTORE),
         "--ks-type", "PKCS12",
         "--ks-pass", f"pass:{KEYSTORE_PASS}",
         "--key-pass", f"pass:{KEYSTORE_PASS}",
         "--out", str(out_apk),
         str(aligned_apk)])
    run([str(BT / "apksigner.bat"), "verify", "--verbose", str(out_apk)])
    print("BUILT:", out_apk)

if __name__ == "__main__":
    main()
