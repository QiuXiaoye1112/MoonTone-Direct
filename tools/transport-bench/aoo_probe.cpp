#ifdef SONOBUS_FORK
#include <aoo/aoo.hpp>
#include <aoo/aoo_opus.h>
#include <opus.h>
#else
#include <aoo.h>
#include <aoo_sink.h>
#include <aoo_source.h>
#include <codec/aoo_opus.h>
#endif

#include <arpa/inet.h>
#include <array>
#include <chrono>
#include <cstring>
#include <fstream>
#include <iostream>
#include <queue>
#include <stdexcept>
#include <string>
#include <thread>
#include <vector>

namespace {
constexpr int rate = 48000;
constexpr int sourceFrames = 480;
constexpr int sinkFrames = 240;
constexpr int durationMs = 16000;

struct Datagram {
    int due;
    unsigned order;
    bool toSink;
    std::vector<unsigned char> data;
    bool operator<(const Datagram& other) const {
        return due > other.due || (due == other.due && order > other.order);
    }
};

struct Network {
    int now = 0;
    int sourceSequence = -1;
    bool firstAudio = false;
    bool loss = false;
    bool jitter = false;
    bool hold = false;
    unsigned order = 0;
    int injectedDrops = 0;
    std::priority_queue<Datagram> packets;
};

struct Link { Network& network; bool toSink; };
struct Events { int underruns = 0, overruns = 0, dropped = 0, resent = 0; };

int deliveryTime(const Network& network) {
    const int now = network.now;
    const int jitter = network.jitter && now % 30 == 0 ? 17 : 5;
    int due = now + jitter;
    for (int start : {5000, 10500}) {
        if (network.hold && now >= start && now < start + 240) due = start + 240 + jitter;
    }
    return due;
}

int enqueue(Link& link, const unsigned char* data, int size) {
    auto& network = link.network;
    // This probe selects OSC mode. Only the first audio message generated for
    // the new input block is eligible for deterministic loss, not its resend.
    if (link.toSink && network.firstAudio && data[0] == '/') {
        const auto* path = reinterpret_cast<const char*>(data);
        const auto* end = static_cast<const char*>(std::memchr(path, 0, size));
        if (end && end - path >= 5 && std::string(path, end).ends_with("/data")) {
            network.firstAudio = false;
            if (network.loss && network.sourceSequence % 53 == 15) {
                ++network.injectedDrops;
                return size;
            }
        }
    }
    const int due = link.toSink ? deliveryTime(network) : network.now + 5;
    network.packets.push({due, network.order++, link.toSink, {data, data + size}});
    return size;
}

#ifdef SONOBUS_FORK
int32_t forkSend(void* user, const char* data, int32_t size) {
    return enqueue(*static_cast<Link*>(user), reinterpret_cast<const unsigned char*>(data), size);
}
int32_t forkEvents(void* user, const aoo_event** events, int32_t count) {
    auto& counts = *static_cast<Events*>(user);
    for (int i = 0; i < count; ++i) {
        const auto* event = events[i];
        if (event->type == AOO_BLOCK_LOST_EVENT)
            counts.dropped += reinterpret_cast<const aoo_block_lost_event*>(event)->count;
        if (event->type == AOO_BLOCK_RESENT_EVENT)
            counts.resent += reinterpret_cast<const aoo_block_resent_event*>(event)->count;
    }
    return 1;
}
#else
AooInt32 AOO_CALL upstreamSend(void* user, const AooByte* data, AooInt32 size,
                               const void*, AooAddrSize, AooFlag) {
    return enqueue(*static_cast<Link*>(user), data, size);
}

void AOO_CALL onEvent(void* user, const AooEvent* event, AooThreadLevel) {
    auto& counts = *static_cast<Events*>(user);
    switch (event->type) {
    case kAooEventBufferUnderrun: ++counts.underruns; break;
    case kAooEventBufferOverrun: ++counts.overruns; break;
    case kAooEventBlockDrop: counts.dropped += event->blockDrop.count; break;
    case kAooEventBlockResend: counts.resent += event->blockResend.count; break;
    default: break;
    }
}

void require(AooError code, const char* operation) {
    if (code != kAooOk) throw std::runtime_error(operation + std::string(": ") + aoo_strerror(code));
}

sockaddr_in endpoint(int port) {
    sockaddr_in address{};
#ifdef __APPLE__
    address.sin_len = sizeof(address);
#endif
    address.sin_family = AF_INET;
    address.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    address.sin_port = htons(port);
    return address;
}
#endif
}

int main(int argc, char** argv) {
    if (argc != 5) {
        std::cerr << "Usage: aoo_probe INPUT.f32 OUTPUT.f32 clean|loss|hold|stress LATENCY_MS\n";
        return 1;
    }
    try {
        std::ifstream input(argv[1], std::ios::binary);
        std::ofstream output(argv[2], std::ios::binary);
        if (!input || !output) throw std::runtime_error("Could not open the PCM files");
        Network network;
        const std::string profile = argv[3];
        if (profile != "clean" && profile != "loss" && profile != "hold" && profile != "stress")
            throw std::runtime_error("Unknown network profile");
        network.loss = profile == "loss" || profile == "stress";
        network.jitter = profile == "stress";
        network.hold = profile == "hold" || profile == "stress";
        const auto latencyMs = std::stoi(argv[4]);
        Link outbound{network, true}, inbound{network, false};
        Events events;
#ifdef SONOBUS_FORK
        aoo_initialize();
        aoo::isource::pointer source(aoo::isource::create(1));
        aoo::isink::pointer sink(aoo::isink::create(1));
        if (!source || !sink) throw std::runtime_error("SonoBus fork allocation failed");
        source->setup(rate, sourceFrames, 2);
        sink->setup(rate, sinkFrames, 2);
        sink->set_buffersize(latencyMs);
        sink->set_dynamic_resampling(1);
        sink->set_resend_limit(16);
        source->set_resend_buffersize(500);
        aoo_format_opus format{{AOO_CODEC_OPUS, 2, rate, sourceFrames}, 96000, 0,
                              OPUS_SIGNAL_MUSIC, OPUS_APPLICATION_AUDIO};
        source->set_format(format.header);
        source->add_sink(&outbound, 1, forkSend);
        source->start();
        const auto ntpStart = aoo_osctime_get();
#else
        const auto latency = latencyMs / 1000.0;
        require(aoo_initialize(nullptr), "initialize");
        auto source = AooSource_new(1);
        auto sink = AooSink_new(1);
        if (!source || !sink) throw std::runtime_error("AOO allocation failed");
        require(AooSource_setup(source, 2, rate, sourceFrames, kAooFixedBlockSize), "source setup");
        require(AooSink_setup(sink, 2, rate, sinkFrames, kAooFixedBlockSize), "sink setup");
        require(AooSink_setLatency(sink, latency), "set latency");
        require(AooSink_setDynamicResampling(sink, kAooTrue), "enable clock correction");
        require(AooSink_setResendData(sink, kAooTrue), "enable resend");
        AooSink_setEventHandler(sink, onEvent, &events, kAooEventModeCallback);
        AooFormatOpus format;
        AooFormatOpus_init(&format, 2, rate, sourceFrames, OPUS_APPLICATION_AUDIO);
        require(AooSource_setFormat(source, &format.header), "set format");
        require(AooSource_setOpusBitrate(source, nullptr, 96000), "set bitrate");
        require(AooSource_setBinaryFormat(source, kAooFalse), "select OSC datagrams");
        require(AooSource_setResendBufferSize(source, 0.5), "set resend history");
        const auto sourceAddress = endpoint(43122);
        const auto sinkAddress = endpoint(43121);
        AooEndpoint peer{&sinkAddress, sizeof(sinkAddress), 1};
        require(AooSource_addSink(source, &peer, kAooTrue), "add sink");
        require(AooSource_startStream(source, 0, nullptr), "start stream");

        const auto ntpStart = aoo_getCurrentNtpTime();
#endif
        const auto start = std::chrono::steady_clock::now();
        std::array<float, sourceFrames * 2> sourcePcm{};
        std::array<float, sourceFrames> sourceLeft{}, sourceRight{};
        float* sourceChannels[] = {sourceLeft.data(), sourceRight.data()};
        std::array<float, sinkFrames> sinkLeft{}, sinkRight{};
        float* sinkChannels[] = {sinkLeft.data(), sinkRight.data()};
        std::array<float, sinkFrames * 2> sinkPcm{};
        for (int now = 0; now < durationMs; now += 5) {
            std::this_thread::sleep_until(start + std::chrono::milliseconds(now));
            network.now = now;
#ifdef SONOBUS_FORK
            const auto timestamp = ntpStart + aoo_osctime_fromseconds(now / 1000.0);
#else
            const auto timestamp = ntpStart + aoo_ntpTimeFromSeconds(now / 1000.0);
#endif
            if (now % 10 == 0) {
                input.read(reinterpret_cast<char*>(sourcePcm.data()), sizeof(sourcePcm));
                if (!input) throw std::runtime_error("Input PCM shorter than probe duration");
                for (int i = 0; i < sourceFrames; ++i) {
                    sourceLeft[i] = sourcePcm[i * 2];
                    sourceRight[i] = sourcePcm[i * 2 + 1];
                }
                ++network.sourceSequence;
                network.firstAudio = true;
#ifdef SONOBUS_FORK
                const aoo_sample* forkChannels[] = {sourceChannels[0], sourceChannels[1]};
                source->process(forkChannels, sourceFrames, timestamp);
#else
                AooSource_process(source, sourceChannels, sourceFrames, timestamp);
#endif
            } else {
                network.firstAudio = false;
            }
            while (!network.packets.empty() && network.packets.top().due <= now) {
                auto packet = network.packets.top();
                network.packets.pop();
#ifdef SONOBUS_FORK
                const auto* data = reinterpret_cast<const char*>(packet.data.data());
                if (packet.toSink) sink->handle_message(data, packet.data.size(), &inbound, forkSend);
                else source->handle_message(data, packet.data.size(), &outbound, forkSend);
#else
                if (packet.toSink) AooSink_handleMessage(sink, packet.data.data(), packet.data.size(),
                                                        &sourceAddress, sizeof(sourceAddress));
                else AooSource_handleMessage(source, packet.data.data(), packet.data.size(),
                                             &sinkAddress, sizeof(sinkAddress));
#endif
            }
            sinkLeft.fill(0);
            sinkRight.fill(0);
#ifdef SONOBUS_FORK
            sink->process(sinkChannels, sinkFrames, timestamp);
            source->send();
            sink->send();
            sink->handle_events(forkEvents, &events);
#else
            AooSink_process(sink, sinkChannels, sinkFrames, timestamp, nullptr, nullptr);
            AooSource_send(source, upstreamSend, &outbound);
            AooSink_send(sink, upstreamSend, &inbound);
#endif
            for (int i = 0; i < sinkFrames; ++i) {
                sinkPcm[i * 2] = sinkLeft[i];
                sinkPcm[i * 2 + 1] = sinkRight[i];
            }
            output.write(reinterpret_cast<char*>(sinkPcm.data()), sizeof(sinkPcm));
        }
#ifndef SONOBUS_FORK
        AooSink_free(sink);
        AooSource_free(source);
        aoo_terminate();
#endif
        std::cout << "Injected drops " << network.injectedDrops;
#ifndef SONOBUS_FORK
        std::cout << ", sink underruns " << events.underruns << ", overruns " << events.overruns;
#endif
        std::cout << ", reported block drops " << events.dropped << ", reported resends "
                  << events.resent << '\n';
    } catch (const std::exception& error) {
        std::cerr << error.what() << '\n';
        return 1;
    }
}
