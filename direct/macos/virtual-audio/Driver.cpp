#include <aspl/Driver.hpp>

#include <CoreAudio/AudioServerPlugIn.h>

namespace {
std::shared_ptr<aspl::Driver> createDriver()
{
    auto tracer = std::make_shared<aspl::Tracer>(aspl::Tracer::Mode::Noop);
    auto context = std::make_shared<aspl::Context>(tracer);

    aspl::DeviceParameters deviceParameters;
    deviceParameters.Name = "MoonTone Audio";
    deviceParameters.Manufacturer = "MoonTone";
    deviceParameters.DeviceUID = "com.halo.moontone.virtualaudio.output";
    deviceParameters.ModelUID = "com.halo.moontone.virtualaudio";
    deviceParameters.SampleRate = 48000;
    deviceParameters.ChannelCount = 2;
    deviceParameters.CanBeDefaultForSystemSounds = false;
    auto device = std::make_shared<aspl::Device>(context, deviceParameters);

    aspl::StreamParameters output;
    output.Direction = aspl::Direction::Output;
    output.Format = {48000, kAudioFormatLinearPCM,
        kAudioFormatFlagIsFloat | kAudioFormatFlagsNativeEndian | kAudioFormatFlagIsPacked,
        8, 1, 8, 2, 32, 0};
    device->AddStreamAsync(output);
    // Publish main output controls for macOS. The sender applies their values to the tapped PCM.
    device->AddVolumeControlAsync(kAudioObjectPropertyScopeOutput);
    device->AddMuteControlAsync(kAudioObjectPropertyScopeOutput);
    auto plugin = std::make_shared<aspl::Plugin>(context);
    plugin->AddDevice(device);
    return std::make_shared<aspl::Driver>(context, plugin);
}
}

extern "C" __attribute__((visibility("default")))
void* MoonToneAudioFactory(CFAllocatorRef, CFUUIDRef type)
{
    if (!type || !CFEqual(type, kAudioServerPlugInTypeUUID)) return nullptr;
    static const auto driver = createDriver();
    return driver->GetReference();
}
