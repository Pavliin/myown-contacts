#!/bin/sh
# Prépare une release : ./scripts/release.sh 0.2.0
#
# - fige le sous-module core/ sur le commit du clone voisin ../myown-android-core (qui doit être
#   poussé), pour que la release se reconstruise à l'identique (CI, F-Droid) ;
# - met à jour versionName et versionCode (MAJEUR*10000 + MINEUR*100 + CORRECTIF) ;
# - renomme la section « Non publié » du CHANGELOG et en tire les notes des stores
#   (fastlane/metadata/android/fr-FR/changelogs/<versionCode>.txt, 500 caractères au plus) ;
# - crée le commit « chore(release): X.Y.Z » et l'étiquette vX.Y.Z.
#
# Rien n'est poussé : relire, puis `git push origin master vX.Y.Z`. L'étiquette déclenche le
# workflow « Release » (APK signé + GitHub Release, AAB pour Google Play).
set -eu

v=${1:-}
case "$v" in
    [0-9]*.[0-9]*.[0-9]*) ;;
    *) echo "usage : $0 MAJEUR.MINEUR.CORRECTIF" >&2; exit 1 ;;
esac
cd "$(dirname "$0")/.."

if [ -n "$(git status --porcelain --ignore-submodules=all)" ]; then
    echo "La copie de travail a des modifications : committer ou mettre de côté d'abord." >&2
    exit 1
fi
if git rev-parse -q --verify "refs/tags/v$v" >/dev/null; then
    echo "L'étiquette v$v existe déjà." >&2
    exit 1
fi
if ! grep -q '^## \[Non publié\]' CHANGELOG.md; then
    echo "CHANGELOG.md n'a pas de section « ## [Non publié] »." >&2
    exit 1
fi

# Bibliothèque commune : même commit que le clone voisin, à condition qu'il soit publié.
if [ -d ../myown-android-core/.git ]; then
    c=$(git -C ../myown-android-core rev-parse HEAD)
    git -C ../myown-android-core fetch -q origin
    if [ -z "$(git -C ../myown-android-core branch -r --contains "$c")" ]; then
        echo "myown-android-core : le commit $c n'est pas poussé. Le pousser d'abord." >&2
        exit 1
    fi
    git -C core fetch -q origin
    git -C core checkout -q "$c"
    git add core
fi

code=$(echo "$v" | awk -F. '{ print $1 * 10000 + $2 * 100 + $3 }')
sed -i -e "s/versionCode = [0-9]*/versionCode = $code/" -e "s/versionName = \"[^\"]*\"/versionName = \"$v\"/" app/build.gradle.kts

# Notes de version : la section « Non publié », sans son titre.
notes=$(awk '/^## \[Non publié\]/ { on = 1; next } /^## \[/ { on = 0 } on' CHANGELOG.md | sed -e '/./,$!d')
if [ -z "$(echo "$notes" | tr -d '[:space:]')" ]; then
    echo "La section « Non publié » du CHANGELOG est vide." >&2
    exit 1
fi
mkdir -p fastlane/metadata/android/fr-FR/changelogs
printf '%s\n' "$notes" | sed -e 's/^### //' | head -c 500 > "fastlane/metadata/android/fr-FR/changelogs/$code.txt"

today=$(date +%Y-%m-%d)
sed -i "s/^## \[Non publié\]/## [Non publié]\n\n## [$v] - $today/" CHANGELOG.md

git add app/build.gradle.kts CHANGELOG.md "fastlane/metadata/android/fr-FR/changelogs/$code.txt"
git commit -q -m "chore(release): $v"
git tag -a "v$v" -m "v$v"
echo "Release v$v prête (versionCode $code). Relire, puis : git push origin master v$v"
