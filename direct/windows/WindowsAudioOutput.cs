using System.Runtime.InteropServices;
using Microsoft.Win32;
using NAudio.CoreAudioApi;
using NAudio.CoreAudioApi.Interfaces;

internal static class WindowsAudioOutput
{
    public const string DisplayName = "MoonTone Direct";
    private const string LegacyDisplayName = "MoonTone Audio";
    public const string CableMissing = "未找到 MoonTone Direct 虚拟声卡。请重新安装或选择保持当前输出。";
    private const string CableAdapter = "VB-Audio Virtual Cable";
    private const string CableInput = "CABLE Input";
    private const string CableMultichannel = "CABLE In 16 Ch";
    private const string CableMultichannelCompact = "CABLE In 16ch";
    private const string CableOutput = "CABLE Output";

    public static string? FindCable(DeviceState state = DeviceState.Active) => FindCableEndpoint(CableInput, state);

    public static string? FindMultichannelCable() =>
        FindCableEndpoint(CableMultichannelCompact, DeviceState.Active)
        ?? FindCableEndpoint(CableMultichannel, DeviceState.Active);

    public static bool UsesDriverVolume()
    {
        // The bundled Pack46 reads this setting at driver initialization. The control panel
        // asks for a reboot after changing it. Missing values leave the driver's gain off.
        const string setting = "VBAudioCableWDM_VolCtl";
        using var machine = RegistryKey.OpenBaseKey(RegistryHive.LocalMachine, RegistryView.Registry64);
        using var vendor = machine.OpenSubKey(@"SOFTWARE\VB-Audio\Cable");
        using var service = machine.OpenSubKey(@"SYSTEM\CurrentControlSet\Services\VB-Cable");
        return (vendor?.GetValue(setting) as int? ?? service?.GetValue(setting) as int? ?? 0) != 0;
    }

    public static MMDevice? OpenCableCapture(MMDeviceEnumerator devices)
    {
        using var inputs = devices.EnumerateAudioEndPoints(DataFlow.Capture, DeviceState.Active);
        foreach (var device in inputs)
        {
            if (MatchesCableEndpoint(device.FriendlyName, CableOutput)) return device;
            device.Dispose();
        }
        return null;
    }

    private static string? FindCableEndpoint(string endpoint, DeviceState state)
    {
        using var devices = new MMDeviceEnumerator();
        using var outputs = devices.EnumerateAudioEndPoints(DataFlow.Render, state);
        string? renamed = null;
        foreach (var candidate in outputs)
        {
            using var device = candidate;
            if (MatchesCableEndpoint(device.FriendlyName, endpoint)) return device.ID;
            if (endpoint == CableInput && renamed is null && HasMoonToneName(device)) renamed = device.ID;
        }
        return renamed;
    }

    internal static bool MatchesCableEndpoint(string name, string endpoint)
    {
        int separator = name.LastIndexOf(" (", StringComparison.Ordinal);
        if (separator < 0 || !name.EndsWith(')')) return false;
        return WithoutInstanceNumber(name[..separator]).Equals(endpoint, StringComparison.OrdinalIgnoreCase)
            && WithoutInstanceNumber(name[(separator + 2)..^1]).Equals(CableAdapter, StringComparison.OrdinalIgnoreCase);
    }

    internal static bool MatchesRenamedCable(string name, string? description, string adapter) =>
        MatchesRenamedWith(name, description, adapter, DisplayName) ||
        MatchesRenamedWith(name, description, adapter, LegacyDisplayName);

    private static bool MatchesRenamedWith(string name, string? description, string adapter, string target) =>
        MatchesCableEndpoint(name, target) ||
        (WithoutInstanceNumber(adapter).Equals(CableAdapter, StringComparison.OrdinalIgnoreCase)
            && (WithoutInstanceNumber(name).Equals(target, StringComparison.OrdinalIgnoreCase)
                || string.Equals(description, target, StringComparison.OrdinalIgnoreCase)));

    private static bool HasMoonToneName(MMDevice device)
    {
        device.Properties.TryGetValue<string>(PropertyKeys.PKEY_Device_DeviceDesc, out var description);
        return MatchesRenamedCable(device.FriendlyName, description, device.DeviceFriendlyName);
    }

    public static bool UsesMoonToneName(string id)
    {
        using var devices = new MMDeviceEnumerator();
        using var output = devices.GetDevice(id);
        return HasMoonToneName(output);
    }

    private static string WithoutInstanceNumber(string name)
    {
        int separator = name.IndexOf("- ", StringComparison.Ordinal);
        return separator > 0 && int.TryParse(name.AsSpan(0, separator), out _) ? name[(separator + 2)..] : name;
    }

    public static void HideMultichannelCable()
    {
        if (FindCable() is null) throw new InvalidOperationException(CableMissing);
        string? extra = FindMultichannelCable();
        if (extra is null) return;
        if (Enum.GetValues<Role>().Any(role => DefaultEndpoint(role) == extra))
            throw new InvalidOperationException("16 声道设备正设为默认输出。请先在 Windows 声音设置中切换输出。");

        object policy = new PolicyConfigClient();
        try { Marshal.ThrowExceptionForHR(((IPolicyConfig)policy).SetEndpointVisibility(extra, 0)); }
        finally { Marshal.ReleaseComObject(policy); }
    }

    public static void RenameCableToAppName()
    {
        string? id = FindCable();
        if (id is null) return;
        using var devices = new MMDeviceEnumerator();
        using var device = devices.GetDevice(id);
        device.Properties.TryGetValue<string>(PropertyKeys.PKEY_Device_DeviceDesc, out var currentDesc);
        if (string.Equals(currentDesc, DisplayName, StringComparison.OrdinalIgnoreCase)) return;

        device.GetPropertyInformation(StorageAccessMode.ReadWrite);
        var key = PropertyKeys.PKEY_Device_DeviceDesc;
        var prop = new PropVariant { vt = (short)VarEnum.VT_LPWSTR, pointerValue = Marshal.StringToCoTaskMemUni(DisplayName) };
        try
        {
            device.Properties.SetValue(key, prop);
            device.Properties.Commit();
        }
        finally
        {
            Marshal.FreeCoTaskMem(prop.pointerValue);
        }
    }

    public static void TryConfigureVirtualAudio()
    {
        try
        {
            if (FindMultichannelCable() is not null) HideMultichannelCable();
        }
        catch (Exception) { }
        try
        {
            RenameCableToAppName();
        }
        catch (Exception) { }
    }

    private static string? DefaultEndpoint(Role role)
    {
        using var devices = new MMDeviceEnumerator();
        if (!devices.TryGetDefaultAudioEndpoint(DataFlow.Render, role, out var output)) return null;
        using (output) return output.ID;
    }

    internal sealed class Session(string target) : IDisposable
    {
        private readonly PlaybackRoute route = new(target, DefaultEndpoint, SetDefaultEndpoint);
        private FileStream? outputLock;

        public void Activate()
        {
            try
            {
                outputLock = File.Open(Path.Combine(Path.GetTempPath(), "MoonToneDirect-AudioOutput.lock"),
                    FileMode.OpenOrCreate, FileAccess.ReadWrite, FileShare.None);
            }
            catch (IOException error)
            {
                throw new InvalidOperationException("无法切换声音输出，请确认其他 MoonTone 窗口已退出音频组。", error);
            }
            route.Activate();
        }

        public void Dispose()
        {
            if (outputLock is null) return;
            try { route.Restore(); }
            finally { outputLock.Dispose(); }
        }
    }

    private static void SetDefaultEndpoint(Role role, string id)
    {
        object policy = new PolicyConfigClient();
        try
        {
            Marshal.ThrowExceptionForHR(((IPolicyConfig)policy).SetDefaultEndpoint(id, role));
        }
        finally { Marshal.ReleaseComObject(policy); }
    }

    // Windows exposes endpoint selection through this COM interface used by desktop audio switchers.
    // Keep the preceding vtable slots in order. MoonTone only calls the last two methods.
    [ComImport, Guid("870AF99C-171D-4F9E-AF0D-E63DF40C2BC9")]
    private class PolicyConfigClient { }

    [ComImport, Guid("F8679F50-850A-41CF-9C72-430F290290C8"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface IPolicyConfig
    {
        void GetMixFormat();
        void GetDeviceFormat();
        void ResetDeviceFormat();
        void SetDeviceFormat();
        void GetProcessingPeriod();
        void SetProcessingPeriod();
        void GetShareMode();
        void SetShareMode();
        void GetPropertyValue();
        void SetPropertyValue();
        [PreserveSig] int SetDefaultEndpoint([MarshalAs(UnmanagedType.LPWStr)] string id, Role role);
        [PreserveSig] int SetEndpointVisibility([MarshalAs(UnmanagedType.LPWStr)] string id, [MarshalAs(UnmanagedType.I2)] short visible);
    }
}
