#!/usr/bin/env bash
# Пересобирает из исходников зависимости ReVanced, которые официально лежат только в GitHub Packages,
# и кладёт их в android/third_party/m2. Нужны: git, JDK 17+, ANDROID_HOME с platforms;android-33 и android-36.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
WORK="${WORK:-$(mktemp -d)}"
OUT="$ROOT/android/third_party/m2"
LOCAL="$HOME/.m2/repository/app/revanced"

git clone -q https://github.com/ReVanced/Apktool "$WORK/Apktool"
# Коммит 2.10.1.1 доступен только через ветку PR #3 форка ReVanced.
git -C "$WORK/Apktool" fetch -q origin refs/pull/3/head
git -C "$WORK/Apktool" checkout -q 49eeed6d   # build: start new dev cycle (2.10.1.1)
# Убираем подпись GPG (нужна только для публикации в GitHub Packages).
python3 - "$WORK/Apktool/build.gradle.kts" <<'PY'
import sys; p=sys.argv[1]; s=open(p).read()
i=s.index('        signing {\n            useGpgCmd()'); j=s.index('}\n',s.index('sign(publishing',i))+2
open(p,'w').write(s[:i]+s[j:])
PY
(cd "$WORK/Apktool" && ./gradlew --no-daemon -q release publishToMavenLocal -x test)

git clone -q --depth 1 -b v3.0.3.r3 https://github.com/ReVanced/multidexlib2 "$WORK/multidexlib2"
(cd "$WORK/multidexlib2" && ./gradlew --no-daemon -q publishToMavenLocal)

git clone -q --depth 1 -b v22.0.2-dev.1 https://github.com/ReVanced/revanced-patcher "$WORK/patcher"
python3 - "$WORK/patcher" <<'PY'
import re, sys
d=sys.argv[1]
p=d+'/settings.gradle.kts'; s=open(p).read()
s=re.sub(r'\n\s*maven \{\s*name = "githubPackages".*?\n\s*\}\n',"\n",s,flags=re.S)
s=s.replace("dependencyResolutionManagement {\n    repositories {\n","dependencyResolutionManagement {\n    repositories {\n        mavenLocal()\n")
open(p,'w').write(s)
p=d+'/build.gradle.kts'; s=open(p).read().replace("    alias(libs.plugins.vanniktech.mavenPublish) apply false\n",""); open(p,'w').write(s)
p=d+'/patcher/build.gradle.kts'; s=open(p).read()
s=s.replace("    alias(libs.plugins.vanniktech.mavenPublish)\n","    `maven-publish`\n")
open(p,'w').write(s[:s.index("mavenPublishing {")])
PY
(cd "$WORK/patcher" && ./gradlew --no-daemon -q publishToMavenLocal -x jvmTest)

rm -rf "$OUT/app/revanced"
mkdir -p "$OUT/app/revanced"
for a in apktool-lib brut.j.common brut.j.dir brut.j.util brut.j.xml multidexlib2 patcher patcher-android; do
  cp -r "$LOCAL/$a" "$OUT/app/revanced/"
done
find "$OUT" -name '*-sources.jar' -o -name '*-javadoc.jar' | xargs -r rm -f
echo "Готово: $OUT"
