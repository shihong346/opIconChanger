#!/usr/bin/env bash
# Usage: bash build-local.sh /path/to/deps /path/to/android-sdk /new/output/dir
# deps: libxposed-api.jar (API 102), annotation.jar (AndroidX), r8.jar (with D8).
# PATH: JDK 17, python3, aapt2, zipalign. No private signing material needed.
set -euo pipefail
deps=${1:?specify dependency directory}
sdk=${2:?specify Android SDK directory}
out=${3:?specify new output directory}
src=$(dirname "$(realpath "$0")")
main="$src/app/src/main"
android="$sdk/platforms/android-35/android.jar"
api="$deps/libxposed-api.jar"
mkdir "$out"
mkdir "$out/classes" "$out/dex" "$out/manifest"
javac --release 17 -encoding UTF-8 -proc:none -cp "$android:$api:$deps/annotation.jar" -d "$out/classes" "$main"/java/io/eta/iconchanger/*.java
python3 "$src/host-tests/run.py" "$out/classes" "$api" "$android"
jar cf "$out/code.jar" -C "$out/classes" .
java -Xmx512m -cp "$deps/r8.jar" com.android.tools.r8.D8 --release --min-api 26 --lib "$android" --classpath "$api" --output "$out/dex" "$out/code.jar"
python3 - "$main" "$out" <<'PY'
from pathlib import Path
from xml.etree import ElementTree as et
import sys
main, out = map(Path,sys.argv[1:])
et.register_namespace('android','http://schemas.android.com/apk/res/android')
doc=et.parse(main/'AndroidManifest.xml')
doc.getroot().set('package','io.github.colorosiconworkshop')
doc.write(out/'manifest/AndroidManifest.xml',encoding='utf-8',xml_declaration=True)
PY
aapt2 link --manifest "$out/manifest/AndroidManifest.xml" -I "$sdk/platforms/android-34/android.jar" --version-code 14 --version-name 1.4-beta-theme-fix --min-sdk-version 26 --target-sdk-version 35 -o "$out/base.apk"
python3 - "$main" "$out" <<'PY'
from pathlib import Path
import sys, zipfile as z
main, out = map(Path,sys.argv[1:])
with z.ZipFile(out/'base.apk') as base, z.ZipFile(out/'unsigned.apk','x') as dest:
    for f in base.infolist(): dest.writestr(f,base.read(f))
    dest.write(out/'dex/classes.dex','classes.dex',compress_type=z.ZIP_DEFLATED)
    for name in ['java_init.list','module.prop','scope.list']:
        entry='META-INF/xposed/'+name
        dest.write(main/'resources'/entry,entry,compress_type=z.ZIP_DEFLATED)
PY
zipalign -p 4 "$out/unsigned.apk" "$out/aligned.apk"
zipalign -c -p 4 "$out/aligned.apk"
echo "Unsigned APK: $out/aligned.apk"
