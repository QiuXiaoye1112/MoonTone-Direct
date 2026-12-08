#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"

revision=47f688ed6bb637ab8b7f4b36864734b2b1f69b6b
digest=6ea01e80b4413881e47975b5bff3dba03deb8b841b077c222c7b54cdc5dcd5d2
version=$(/usr/libexec/PlistBuddy -c 'Print CFBundleShortVersionString' virtual-audio/Info.plist)
package="MoonToneAudio-$version.pkg"
archive="$PWD/build/libaspl-3.1.2.tar.gz"
source="$PWD/build/libaspl-3.1.2"
mkdir -p build
if [[ ! -f "$archive" ]]; then
    curl --fail --location --retry 2 "https://codeload.github.com/gavv/libASPL/tar.gz/$revision" -o "$archive.tmp"
    mv "$archive.tmp" "$archive"
fi
printf '%s  %s\n' "$digest" "$archive" | shasum -a 256 -c
if [[ ! -f "$source/src/Driver.cpp" ]]; then
    mkdir -p "$source"
    tar -xzf "$archive" --strip-components 1 -C "$source"
fi

stage=$(mktemp -d "$PWD/build/.virtual-audio.XXXXXX")
trap 'rm -r "$stage"' EXIT
driver="$stage/payload/MoonToneAudio.driver"
mkdir -p "$driver/Contents/MacOS" "$driver/Contents/Resources"
xcrun clang++ -std=c++17 -O2 -DNDEBUG -arch arm64 -arch x86_64 -mmacosx-version-min=14.2 \
    -Wno-invalid-offsetof -Wno-reorder-init-list -fvisibility=hidden -bundle -I "$source/include" \
    -framework CoreFoundation -framework CoreAudio \
    "$source"/src/*.cpp virtual-audio/Driver.cpp -o "$driver/Contents/MacOS/MoonToneAudio"
cp virtual-audio/Info.plist "$driver/Contents/"
cp "$source/LICENSE" "$driver/Contents/Resources/libASPL-LICENSE.txt"
codesign --force --sign "${MOONTONE_SIGN_IDENTITY:--}" "$driver"
pkgbuild --root "$stage/payload" --component-plist virtual-audio/Components.plist \
    --install-location /Library/Audio/Plug-Ins/HAL --identifier com.halo.moontone.virtualaudio.pkg \
    --version "$version" "$stage/$package"
ditto "$driver" "build/MoonToneAudio.driver"
mv "$stage/$package" build/
