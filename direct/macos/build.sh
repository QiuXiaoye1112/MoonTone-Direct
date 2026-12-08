#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"

version=1.6.1
archive="$PWD/build/opus-$version.tar.gz"
source_dir="$PWD/build/opus-$version-macos14.2"
app="build/MoonTone Direct.app"
mkdir -p build "$app/Contents/MacOS" "$app/Contents/Resources"
if [[ ! -f "$archive" ]]; then
    curl --fail --location --retry 2 "https://downloads.xiph.org/releases/opus/opus-$version.tar.gz" -o "$archive.tmp"
    mv "$archive.tmp" "$archive"
fi
printf '6ffcb593207be92584df15b32466ed64bbec99109f007c82205f0194572411a1  %s\n' "$archive" | shasum -a 256 -c
if [[ ! -f "$source_dir/Makefile" ]]; then
    mkdir -p "$source_dir"
    tar -xzf "$archive" --strip-components 1 -C "$source_dir"
    (
        cd "$source_dir"
        CFLAGS="-O2 -mmacosx-version-min=14.2" LDFLAGS="-mmacosx-version-min=14.2" \
            ./configure --disable-shared --disable-extra-programs --disable-doc
    )
fi
make -C "$source_dir" -j "$(sysctl -n hw.logicalcpu)" libopus.la
cp Info.plist "$app/Contents/"
cp AppIcon.icns "$app/Contents/Resources/AppIcon.icns"
cp ../../LICENSE "$app/Contents/Resources/MoonTone-LICENSE.txt"
cp "$source_dir/COPYING" "$app/Contents/Resources/Opus-COPYING.txt"
target="$(uname -m)-apple-macosx14.2"
xcrun clang -std=c11 -O2 -target "$target" -c AudioRing/CaptureRing.c -o build/CaptureRing.o
swiftc -O -target "$target" -I AudioRing -I COpus -Xcc "-I$source_dir/include" \
    build/CaptureRing.o "$source_dir/.libs/libopus.a" Tap.swift Sender.swift SendVolume.swift RoomDiscovery.swift GroupWindow.swift main.swift \
    -o "$app/Contents/MacOS/MoonToneDirect"
codesign --force --sign "${MOONTONE_SIGN_IDENTITY:--}" "$app"
