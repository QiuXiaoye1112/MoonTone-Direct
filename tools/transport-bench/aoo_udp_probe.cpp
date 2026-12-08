#include <aoo.h>
#include <aoo_sink.h>
#include <aoo_source.h>
#include <codec/aoo_opus.h>

#include <arpa/inet.h>
#include <unistd.h>
#include <array>
#include <chrono>
#include <cmath>
#include <cstring>
#include <iostream>
#include <memory>
#include <stdexcept>
#include <thread>

namespace {
constexpr int rate = 48000;
constexpr int blocks = 1200;
constexpr int blockFrames = 480;
constexpr double pi = 3.14159265358979323846;

sockaddr_in address(const char* host, int port) {
    sockaddr_in result{};
#ifdef __APPLE__
    result.sin_len = sizeof(result);
#endif
    result.sin_family = AF_INET;
    result.sin_port = htons(port);
    if (inet_pton(AF_INET, host, &result.sin_addr) != 1) throw std::runtime_error("Invalid IPv4 address");
    return result;
}

struct Socket {
    int fd = socket(AF_INET, SOCK_DGRAM, 0);
    ~Socket() { if (fd >= 0) close(fd); }
};

AooInt32 AOO_CALL sendPacket(void* user, const AooByte* data, AooInt32 size,
                             const void* address, AooAddrSize length, AooFlag) {
    return sendto(*static_cast<int*>(user), data, size, MSG_DONTWAIT,
                  static_cast<const sockaddr*>(address), length);
}

void check(AooError error, const char* context) {
    if (error != kAooOk) throw std::runtime_error(std::string(context) + ": " + aoo_strerror(error));
}
}

int main(int argc, char** argv) {
    const bool send = argc == 4 && std::strcmp(argv[1], "send") == 0;
    const bool receive = argc == 3 && std::strcmp(argv[1], "receive") == 0;
    if (!send && !receive) {
        std::cerr << "Usage: aoo_udp_probe send TARGET_IP PORT | receive PORT\n";
        return 1;
    }
    try {
        check(aoo_initialize(nullptr), "initialize");
        Socket socket;
        const int port = std::stoi(argv[send ? 3 : 2]);
        const auto local = address("0.0.0.0", send ? 0 : port);
        if (socket.fd < 0 || bind(socket.fd, reinterpret_cast<const sockaddr*>(&local), sizeof(local)) < 0)
            throw std::runtime_error("Could not bind UDP socket");
        std::unique_ptr<AooSource, decltype(&AooSource_free)> source(nullptr, AooSource_free);
        std::unique_ptr<AooSink, decltype(&AooSink_free)> sink(nullptr, AooSink_free);
        if (send) {
            source.reset(AooSource_new(1));
            check(AooSource_setup(source.get(), 2, rate, blockFrames, kAooFixedBlockSize), "source setup");
            const auto target = address(argv[2], port);
            const AooEndpoint peer{&target, sizeof(target), 1};
            check(AooSource_addSink(source.get(), &peer, kAooTrue), "add sink");
            AooFormatOpus format;
            AooFormatOpus_init(&format, 2, rate, blockFrames, OPUS_APPLICATION_AUDIO);
            check(AooSource_setFormat(source.get(), &format.header), "set Opus format");
            check(AooSource_setOpusBitrate(source.get(), nullptr, 96000), "set bitrate");
            check(AooSource_startStream(source.get(), 0, nullptr), "start source");
        } else {
            sink.reset(AooSink_new(1));
            check(AooSink_setup(sink.get(), 2, rate, blockFrames, kAooFixedBlockSize), "sink setup");
            check(AooSink_setLatency(sink.get(), 0.15), "sink latency");
        }

        std::array<float, blockFrames> left{}, right{};
        AooSample* channels[] = {left.data(), right.data()};
        std::array<AooByte, 4096> packet{};
        unsigned datagrams = 0, audioBlocks = 0;
        auto start = std::chrono::steady_clock::now();
        auto ntpStart = aoo_getCurrentNtpTime();
        std::cout << (send ? "Sender ready" : "Receiver ready") << std::endl;
        for (int tick = 0; tick < blocks; ++tick) {
            std::this_thread::sleep_until(start + std::chrono::milliseconds(tick * 10));
            auto timestamp = ntpStart + aoo_ntpTimeFromSeconds(tick / 100.0);
            for (;;) {
                sockaddr_storage peer{};
                socklen_t length = sizeof(peer);
                auto size = recvfrom(socket.fd, packet.data(), packet.size(), MSG_DONTWAIT,
                                     reinterpret_cast<sockaddr*>(&peer), &length);
                if (size <= 0) break;
                ++datagrams;
                if (send) AooSource_handleMessage(source.get(), packet.data(), size, &peer, length);
                else AooSink_handleMessage(sink.get(), packet.data(), size, &peer, length);
            }
            if (send) {
                for (int i = 0; i < blockFrames; ++i) {
                    const auto sample = 0.035f * std::sin(2 * pi * 733 * (tick * blockFrames + i) / rate);
                    left[i] = right[i] = sample;
                }
                AooSource_process(source.get(), channels, blockFrames, timestamp);
                AooSource_send(source.get(), sendPacket, &socket.fd);
            } else {
                left.fill(0);
                right.fill(0);
                AooSink_process(sink.get(), channels, blockFrames, timestamp, nullptr, nullptr);
                AooSink_send(sink.get(), sendPacket, &socket.fd);
                for (float sample : left) {
                    if (std::abs(sample) > 0.005) { ++audioBlocks; break; }
                }
            }
        }
        std::cout << "Received UDP datagrams: " << datagrams << ", decoded nonzero audio blocks: " << audioBlocks << '\n';
        sink.reset();
        source.reset();
        aoo_terminate();
        if (receive && audioBlocks < 100) return 2;
    } catch (const std::exception& error) {
        std::cerr << error.what() << '\n';
        return 1;
    }
}
