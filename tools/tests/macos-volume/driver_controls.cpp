#include <CoreAudio/AudioServerPlugIn.h>
#include <cassert>
#include <cmath>
#include <cstdio>
#include <dlfcn.h>
#include <unistd.h>

namespace {
OSStatus changed(AudioServerPlugInHostRef, AudioObjectID, UInt32, const AudioObjectPropertyAddress*) { return noErr; }
OSStatus copy(AudioServerPlugInHostRef, CFStringRef, CFPropertyListRef* value) { *value = nullptr; return noErr; }
OSStatus write(AudioServerPlugInHostRef, CFStringRef, CFPropertyListRef) { return noErr; }
OSStatus remove(AudioServerPlugInHostRef, CFStringRef) { return noErr; }
OSStatus configure(AudioServerPlugInHostRef, AudioObjectID, UInt64, void*) { return noErr; }

template <typename T>
bool read(AudioServerPlugInDriverRef driver, AudioObjectID object, AudioObjectPropertySelector selector, T& value,
          AudioObjectPropertyScope scope = kAudioObjectPropertyScopeGlobal)
{
    AudioObjectPropertyAddress address{selector, scope, kAudioObjectPropertyElementMain};
    UInt32 size = 0;
    return (*driver)->GetPropertyData(driver, object, getpid(), &address, 0, nullptr, sizeof(T), &size, &value) == noErr
        && size == sizeof(T);
}

template <typename T>
void set(AudioServerPlugInDriverRef driver, AudioObjectID control, AudioObjectPropertySelector selector, T value)
{
    AudioObjectPropertyAddress address{selector, kAudioObjectPropertyScopeOutput, kAudioObjectPropertyElementMain};
    Boolean writable = false;
    assert((*driver)->IsPropertySettable(driver, control, getpid(), &address, &writable) == noErr && writable);
    assert((*driver)->SetPropertyData(driver, control, getpid(), &address, 0, nullptr, sizeof(T), &value) == noErr);
}
}

int main(int argc, char** argv)
{
    assert(argc == 2);
    void* module = dlopen(argv[1], RTLD_NOW | RTLD_LOCAL);
    if (!module) { std::fprintf(stderr, "%s\n", dlerror()); return 1; }
    using Factory = void* (*)(CFAllocatorRef, CFUUIDRef);
    auto factory = reinterpret_cast<Factory>(dlsym(module, "MoonToneAudioFactory"));
    assert(factory);
    auto driver = static_cast<AudioServerPlugInDriverRef>(factory(nullptr, kAudioServerPlugInTypeUUID));
    assert(driver);
    static const AudioServerPlugInHostInterface host{changed, copy, write, remove, configure};
    assert((*driver)->Initialize(driver, &host) == noErr);

    AudioObjectID device = kAudioObjectUnknown;
    for (int i = 0; i < 30 && !read(driver, kAudioObjectPlugInObject, kAudioPlugInPropertyDeviceList, device); ++i)
        usleep(20000);
    assert(device != kAudioObjectUnknown);

    AudioObjectID controls[2]{};
    assert(read(driver, device, kAudioObjectPropertyControlList, controls));
    AudioObjectID volume = kAudioObjectUnknown, mute = kAudioObjectUnknown;
    for (AudioObjectID control : controls) {
        AudioClassID type = 0;
        AudioObjectPropertyScope scope = 0;
        AudioObjectPropertyElement element = 1;
        assert(read(driver, control, kAudioObjectPropertyClass, type));
        assert(read(driver, control, kAudioControlPropertyScope, scope) && scope == kAudioObjectPropertyScopeOutput);
        assert(read(driver, control, kAudioControlPropertyElement, element) && element == kAudioObjectPropertyElementMain);
        if (type == kAudioVolumeControlClassID) volume = control;
        if (type == kAudioMuteControlClassID) mute = control;
    }
    assert(volume != kAudioObjectUnknown && mute != kAudioObjectUnknown);

    Float32 level = 0;
    assert(read(driver, volume, kAudioLevelControlPropertyScalarValue, level, kAudioObjectPropertyScopeOutput) && level == 1);
    set(driver, volume, kAudioLevelControlPropertyScalarValue, 0.5f);
    assert(read(driver, volume, kAudioLevelControlPropertyScalarValue, level, kAudioObjectPropertyScopeOutput)
        && std::abs(level - 0.5f) < 0.02f);
    set(driver, volume, kAudioLevelControlPropertyScalarValue, 0.0f);
    assert(read(driver, volume, kAudioLevelControlPropertyScalarValue, level, kAudioObjectPropertyScopeOutput) && level == 0);

    UInt32 muted = 1;
    assert(read(driver, mute, kAudioBooleanControlPropertyValue, muted, kAudioObjectPropertyScopeOutput) && muted == 0);
    set(driver, mute, kAudioBooleanControlPropertyValue, UInt32{1});
    assert(read(driver, mute, kAudioBooleanControlPropertyValue, muted, kAudioObjectPropertyScopeOutput) && muted == 1);
    set(driver, mute, kAudioBooleanControlPropertyValue, UInt32{0});
    assert(read(driver, mute, kAudioBooleanControlPropertyValue, muted, kAudioObjectPropertyScopeOutput) && muted == 0);
    std::puts("PASS Main output volume and mute in MoonTone Audio driver");
}
