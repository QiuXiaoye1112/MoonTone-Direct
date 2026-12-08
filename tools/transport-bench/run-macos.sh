#!/bin/bash
set -euo pipefail

if [[ $# != 5 ]]; then
    echo "Usage: $0 AOO_CHECKOUT SONOBUS_CHECKOUT OUTPUT_DIRECTORY JDK_DIRECTORY KOTLINC" >&2
    exit 2
fi
aoo=$(cd "$1" && pwd)
sonobus=$(cd "$2" && pwd)
mkdir -p "$3"
output=$(cd "$3" && pwd)
jdk="$4"
kotlinc="$5"
jni_headers=${BENCH_JNI_HEADERS:-"$jdk/include"}
bench=$(cd "$(dirname "$0")" && pwd)
repo=$(cd "$bench/../.." && pwd)
opus="$(brew --prefix opus)"
python=${BENCH_PYTHON:-python3}

cmake -S "$aoo" -B "$output/aoo-build" -G Ninja \
    -DCMAKE_POLICY_VERSION_MINIMUM=3.5 -DCMAKE_BUILD_TYPE=Release \
    -DAOO_BUILD_SHARED_LIBRARY=ON -DAOO_BUILD_EXAMPLES=ON \
    -DAOO_LOCAL_OPUS=ON -DAOO_LOCAL_PORTAUDIO=ON
cmake --build "$output/aoo-build"

clang++ -std=c++20 -O2 -I "$aoo/include" -I "$aoo/deps/opus/include" "$bench/aoo_probe.cpp" \
    -L "$output/aoo-build/aoo" -laoo -Wl,-rpath,"$output/aoo-build/aoo" -o "$output/aoo-probe"
clang++ -std=c++17 -O2 -I "$aoo/include" -I "$aoo/deps/opus/include" "$bench/aoo_udp_probe.cpp" \
    -L "$output/aoo-build/aoo" -laoo -Wl,-rpath,"$output/aoo-build/aoo" -o "$output/aoo-udp-probe"

fork="$sonobus/deps/aoo"
clang++ -std=c++20 -O2 -DSONOBUS_FORK -DAOO_STATIC -DUSE_CODEC_OPUS=1 \
    -I "$fork/lib" -I "$fork/deps" -I "$fork/deps/oscpack" \
    -I "$opus/include" -I "$opus/include/opus" "$bench/aoo_probe.cpp" \
    "$fork"/lib/src/{source,sink,common,time,sync,codec_pcm,codec_opus}.cpp \
    "$fork"/deps/oscpack/osc/{OscOutboundPacketStream,OscTypes,OscReceivedElements}.cpp \
    -L "$opus/lib" -lopus -o "$output/sonobus-probe"

clang -dynamiclib -O2 -I "$jni_headers" -I "$jdk/include/darwin" -I "$opus/include/opus" \
    "$repo/direct/android/src/main/jni/decoder.c" -L "$opus/lib" -lopus -o "$output/libdirect-decoder.dylib"
direct="$repo/direct/android/src/main/java/com/halo/moontone/direct"
shared="$repo/echolink-app/app/src/main/java/com/halo/moontone/multi"
JAVA_HOME="$jdk" "$kotlinc" "$bench"/{SystemClock,DirectProbe}.kt \
    "$direct"/{ArrivalBufferTarget,SourceVolume,Stream}.kt "$shared"/{PcmProtocol,StereoDriftBuffer}.kt \
    -include-runtime -d "$output/direct-probe.jar"

"$python" "$bench/fixture.py" "$output" "$opus/lib/libopus.dylib"
for profile in clean loss hold stress; do
    "$output/aoo-probe" "$output/input.f32" "$output/aoo-$profile-40.f32" "$profile" 40
    "$jdk/bin/java" -Djava.library.path="$output" -jar "$output/direct-probe.jar" \
        "$output/$profile.trace" "$output/direct-$profile-adaptive.f32" adaptive
done
for latency in 300 480; do
    "$output/aoo-probe" "$output/input.f32" "$output/aoo-stress-$latency.f32" stress "$latency"
done
"$jdk/bin/java" -Djava.library.path="$output" -jar "$output/direct-probe.jar" \
    "$output/stress.trace" "$output/direct-stress-stable.f32" stable
for profile in clean loss stress; do
    "$output/sonobus-probe" "$output/input.f32" "$output/sono-$profile-40.f32" "$profile" 40
done
"$output/sonobus-probe" "$output/input.f32" "$output/sono-stress-300.f32" stress 300
"$python" "$bench/metrics.py" "$output/input.f32" "$output"/{aoo,direct,sono}-*.f32
