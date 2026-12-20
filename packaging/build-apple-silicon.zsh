#!/bin/zsh
# Build Clamy for Apple Silicon (arm64) only — macOS Intel support is ending (fall 2027),
# so the macOS app/DMA/PKG are native arm64 with a bundled Java 27 runtime.
# Refuses to run on Intel: a universal/Intel build must be made deliberately, not by accident.
set -e
cd "$(dirname "$0")/.."

if [[ "$(uname -m)" != "arm64" ]]; then
  echo "ERROR: this script must run on Apple Silicon (uname -m is $(uname -m))." >&2
  exit 1
fi

./build.sh

WORK=build-apple-silicon
rm -rf "$WORK"
mkdir -p "$WORK/app-input/assets" "$WORK/dist-arm"
cp Clamy.jar "$WORK/app-input/"
cp assets/logo.png assets/background.png "$WORK/app-input/assets/"
mkdir -p "$WORK/app-input/assets/fonts"
cp assets/fonts/*.ttf "$WORK/app-input/assets/fonts/" 2>/dev/null || true

jpackage --type app-image --name Clamy \
  --input "$WORK/app-input" --main-jar Clamy.jar --main-class ClamyApp \
  --dest "$WORK/dist-arm" --icon Clamy.icns \
  --app-version 1.0.0 --mac-package-name Clamy \
  --mac-package-identifier com.clamy.launcher

APP="$WORK/dist-arm/Clamy.app"

# --- architecture audit: every Mach-O file must be arm64, nothing x86_64 ---
python3 - "$APP" <<'PY'
import pathlib, subprocess, sys
app = pathlib.Path(sys.argv[1])
MAGICS = {b'\xfe\xed\xfa\xce', b'\xce\xfa\xed\xfe', b'\xcf\xfa\xed\xfe', b'\xfe\xed\xfa\xcf', b'\xca\xfe\xba\xbe', b'\xbe\xba\xfe\xca'}
checked = bad = 0
for f in app.rglob("*"):
    if not f.is_file() or f.is_symlink():
        continue
    try:
        with open(f, "rb") as fh:
            if fh.read(4) not in MAGICS:
                continue
    except Exception:
        continue
    checked += 1
    out = subprocess.run(["lipo", "-info", str(f)], capture_output=True, text=True).stdout
    archs = out.rsplit("are:", 1)[-1] if "are:" in out else out.rsplit("is architecture:", 1)[-1]
    if "x86_64" in archs or "i386" in archs or "arm64" not in archs:
        print(f"NOT pure arm64: {f.relative_to(app)} -> {archs.strip()}")
        bad += 1
print(f"Mach-O audit: {checked} files checked, {bad} non-arm64")
sys.exit(1 if bad else 0)
PY

lipo -info "$APP/Contents/MacOS/Clamy"
codesign --verify --deep --strict "$APP"

# --- install into dist/ (app + .dmg + .pkg) ---
rm -rf dist/Clamy.app.old
mv dist/Clamy.app dist/Clamy.app.old 2>/dev/null || true
cp -R "$APP" dist/Clamy.app

mkdir -p "$WORK/dmg-stage"
cp -R "$APP" "$WORK/dmg-stage/Clamy.app"
ln -s /Applications "$WORK/dmg-stage/Applications"
hdiutil create -volname Clamy -srcfolder "$WORK/dmg-stage" -format UDZO -ov "$WORK/Clamy.dmg" >/dev/null
mv "$WORK/Clamy.dmg" dist/Clamy.dmg

pkgbuild --component "$APP" --install-location /Applications \
  --identifier com.clamy.launcher --version 1.0.0 "$WORK/Clamy.pkg" >/dev/null
mv "$WORK/Clamy.pkg" dist/Clamy.pkg

hdiutil verify dist/Clamy.dmg >/dev/null && echo "DMG verified"
rm -rf dist/Clamy.app.old "$WORK"
echo "Apple Silicon build OK:"
ls -lh dist/Clamy.dmg dist/Clamy.pkg
lipo -info dist/Clamy.app/Contents/MacOS/Clamy
grep JAVA_VERSION dist/Clamy.app/Contents/runtime/Contents/Home/release | head -1
