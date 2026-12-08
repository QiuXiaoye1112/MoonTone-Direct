#include "aoo.h"
#include "resampler.hpp"

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdio>
#include <numbers>
#include <stdexcept>

namespace {
constexpr int sampleRate = 48000;
constexpr int inputBlock = 480;
constexpr int outputBlock = 240;
constexpr int channels = 2;

void measure(int adjustment) {
    aoo::dynamic_resampler resampler;
    resampler.setup(inputBlock, outputBlock, true, sampleRate, sampleRate,
                    false, channels, kAooResampleCubic);
    resampler.update(sampleRate + adjustment, sampleRate);
    std::array<AooSample, inputBlock * channels> input{};
    std::array<AooSample, outputBlock * channels> output{};
    int frame = 0;
    auto write = [&] {
        for (int i = 0; i < inputBlock; ++i, ++frame) {
            input[i * channels] = static_cast<AooSample>(frame) / 32768;
            input[i * channels + 1] = static_cast<AooSample>(
                12000 * std::sin(2 * std::numbers::pi * 5100 * frame / sampleRate) / 32768);
        }
        if (!resampler.write(input.data(), inputBlock)) throw std::runtime_error("AOO write failed");
    };
    write();
    double previous = 0;
    double minStep = 2;
    double maxStep = 0;
    double maxToneStep = 0;
    double previousTone = 0;
    for (int block = 0; block < 125; ++block) {
        if (block % 2 == 0) write();
        if (!resampler.read(output.data(), outputBlock)) throw std::runtime_error("AOO read failed");
        for (int i = 0; i < outputBlock; ++i) {
            double position = output[i * channels] * 32768;
            double tone = output[i * channels + 1] * 32768;
            if (block > 0) {
                double step = position - previous;
                minStep = std::min(minStep, step);
                maxStep = std::max(maxStep, step);
                maxToneStep = std::max(maxToneStep, std::abs(tone - previousTone));
            }
            previous = position;
            previousTone = tone;
        }
    }
    std::printf("clock offset=%+d Hz ramp step=[%.6f, %.6f] max 5.1kHz sample step=%.0f\n",
                adjustment, minStep, maxStep, maxToneStep);
}
}

int main() {
    if (aoo_initialize(nullptr) != kAooOk) return 1;
    measure(0);
    measure(-10);
    measure(10);
    aoo_terminate();
}
