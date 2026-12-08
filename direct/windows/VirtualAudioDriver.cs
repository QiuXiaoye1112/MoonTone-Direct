using System.Diagnostics;
using System.IO.Compression;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Security.Principal;
using System.Text;
using Microsoft.Win32;
using NAudio.CoreAudioApi;

internal static class VirtualAudioDriver
{
    public const string DisplayName = WindowsAudioOutput.DisplayName;
    private const string ResourceName = "VBCABLE_Driver_Pack46.zip";
    private const string SetupFileName = "VBCABLE_Setup_x64.exe";
    private const string ExpectedSha256 = "BC44E8974191A5A2427D6C979E2DAB08DBB09925F3F435DFA2F0BA3E45B6EB90";
    private const string UninstallRegKey = @"SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\MoonTone Direct";
    private const string LegacyHardwareId = @"ROOT\VirtualAudioDriver";
    private const string LegacyInfFileName = "VirtualAudioDriver.inf";
    private static readonly Guid MediaClassGuid = new("4d36e96c-e325-11ce-bfc1-08002be10318");

    public static bool IsAdministrator()
    {
        if (!OperatingSystem.IsWindows()) return false;
        using var identity = WindowsIdentity.GetCurrent();
        return new WindowsPrincipal(identity).IsInRole(WindowsBuiltInRole.Administrator);
    }

    public static string? FindRenderEndpoint(DeviceState state = DeviceState.Active) =>
        WindowsAudioOutput.FindCable(state);

    public static async Task<bool> InstallSilentAsync()
    {
        if (FindRenderEndpoint() is not null)
        {
            WindowsAudioOutput.TryConfigureVirtualAudio();
            if (IsAdministrator())
            {
                await CleanupLegacyMttDriverAsync();
                RegisterSystemUninstall();
            }
            return false;
        }

        if (!IsAdministrator())
        {
            string exe = Environment.ProcessPath
                ?? throw new InvalidOperationException("无法定位当前程序路径。");
            using var helper = Process.Start(new ProcessStartInfo(exe, "--install-driver")
            {
                UseShellExecute = true,
                Verb = "runas",
                WindowStyle = ProcessWindowStyle.Hidden,
                WorkingDirectory = AppContext.BaseDirectory
            }) ?? throw new InvalidOperationException("无法启动虚拟声卡配置。");
            await helper.WaitForExitAsync();
            if (helper.ExitCode == 0) return false;
            if (helper.ExitCode == 3010) return true;
            throw new InvalidOperationException($"虚拟声卡配置失败（退出码 {helper.ExitCode}）。");
        }

        await CleanupLegacyMttDriverAsync();

        int exitCode = await RunEmbeddedSetupAsync("-i -h");
        if (exitCode != 0 && exitCode != 3010)
            throw new InvalidOperationException($"虚拟声卡安装失败（退出码 {exitCode}）。");

        RegisterSystemUninstall();

        if (await WaitForEndpointAsync(attempts: 10, delayMs: 250))
        {
            WindowsAudioOutput.TryConfigureVirtualAudio();
            return false;
        }

        await TryRestartAudioServiceAsync();

        if (await WaitForEndpointAsync(attempts: 20, delayMs: 300))
        {
            WindowsAudioOutput.TryConfigureVirtualAudio();
            return false;
        }
        return true;
    }

    public static async Task UninstallSilentAsync()
    {
        if (!IsAdministrator())
        {
            string exe = Environment.ProcessPath
                ?? throw new InvalidOperationException("无法定位当前程序路径。");
            using var helper = Process.Start(new ProcessStartInfo(exe, "--uninstall-driver")
            {
                UseShellExecute = true,
                Verb = "runas",
                WindowStyle = ProcessWindowStyle.Hidden,
                WorkingDirectory = AppContext.BaseDirectory
            }) ?? throw new InvalidOperationException("无法卸载虚拟声卡驱动。");
            await helper.WaitForExitAsync();
            return;
        }

        await CleanupLegacyMttDriverAsync();
        try { await RunEmbeddedSetupAsync("-u -h"); }
        catch (Exception) { }
        await TryRestartAudioServiceAsync();
    }

    public static async Task UninstallAppAsync()
    {
        if (!IsAdministrator())
        {
            string exe = Environment.ProcessPath
                ?? throw new InvalidOperationException("无法定位当前程序路径。");
            using var helper = Process.Start(new ProcessStartInfo(exe, "--uninstall-app")
            {
                UseShellExecute = true,
                Verb = "runas",
                WindowStyle = ProcessWindowStyle.Hidden,
                WorkingDirectory = AppContext.BaseDirectory
            });
            if (helper is not null) await helper.WaitForExitAsync();
            return;
        }

        await UninstallSilentAsync();

        try
        {
            string desktopLink = Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory), "MoonTone Direct.lnk");
            if (File.Exists(desktopLink)) File.Delete(desktopLink);
        }
        catch (Exception) { }

        try
        {
            Registry.LocalMachine.DeleteSubKeyTree(UninstallRegKey, throwOnMissingSubKey: false);
        }
        catch (Exception) { }

        try
        {
            string? exe = Environment.ProcessPath;
            string appDir = AppContext.BaseDirectory.TrimEnd('\\');
            string programFiles = Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles);
            if (appDir.StartsWith(programFiles, StringComparison.OrdinalIgnoreCase) &&
                appDir.EndsWith("MoonTone Direct", StringComparison.OrdinalIgnoreCase))
            {
                Process.Start(new ProcessStartInfo("cmd.exe",
                    $"/c ping 127.0.0.1 -n 2 >nul & rmdir /s /q \"{appDir}\"")
                {
                    UseShellExecute = false,
                    CreateNoWindow = true,
                    WindowStyle = ProcessWindowStyle.Hidden
                });
            }
            else if (!string.IsNullOrEmpty(exe) && File.Exists(exe))
            {
                Process.Start(new ProcessStartInfo("cmd.exe",
                    $"/c ping 127.0.0.1 -n 2 >nul & del /f /q \"{exe}\"")
                {
                    UseShellExecute = false,
                    CreateNoWindow = true,
                    WindowStyle = ProcessWindowStyle.Hidden
                });
            }
        }
        catch (Exception) { }
    }

    private static void RegisterSystemUninstall()
    {
        try
        {
            string? exe = Environment.ProcessPath;
            if (string.IsNullOrEmpty(exe)) return;
            using var key = Registry.LocalMachine.CreateSubKey(UninstallRegKey);
            key.SetValue("DisplayName", DisplayName);
            key.SetValue("Publisher", "MoonTone");
            key.SetValue("DisplayVersion", "0.4.6");
            key.SetValue("DisplayIcon", exe);
            key.SetValue("UninstallString", $"\"{exe}\" --uninstall-app");
        }
        catch (Exception) { }
    }

    private static async Task<int> RunEmbeddedSetupAsync(string arguments)
    {
        var staging = Directory.CreateTempSubdirectory("MoonTone-AudioDriver-");
        try
        {
            string setup = await Task.Run(() => ExtractEmbeddedSetup(staging.FullName));
            using var installer = Process.Start(new ProcessStartInfo(setup, arguments)
            {
                UseShellExecute = false,
                CreateNoWindow = true,
                WindowStyle = ProcessWindowStyle.Hidden,
                WorkingDirectory = staging.FullName
            }) ?? throw new InvalidOperationException("无法启动虚拟声卡驱动安装。");
            await installer.WaitForExitAsync();
            return installer.ExitCode;
        }
        finally
        {
            try { staging.Delete(recursive: true); }
            catch (IOException) { }
            catch (UnauthorizedAccessException) { }
        }
    }

    private static string ExtractEmbeddedSetup(string stagingDirectory)
    {
        using Stream resource = Assembly.GetExecutingAssembly().GetManifestResourceStream(ResourceName)
            ?? throw new InvalidOperationException("程序内缺少虚拟声卡驱动资源。");
        using var buffer = new MemoryStream();
        resource.CopyTo(buffer);
        byte[] bytes = buffer.ToArray();
        string actualHash = Convert.ToHexString(SHA256.HashData(bytes));
        if (!string.Equals(actualHash, ExpectedSha256, StringComparison.OrdinalIgnoreCase))
            throw new InvalidDataException("内置虚拟声卡驱动校验失败。");

        buffer.Position = 0;
        using var archive = new ZipArchive(buffer, ZipArchiveMode.Read);
        if (archive.GetEntry(SetupFileName) is null)
            throw new InvalidDataException("内置驱动包不完整。");
        archive.ExtractToDirectory(stagingDirectory);
        return Path.Combine(stagingDirectory, SetupFileName);
    }

    private static async Task<bool> WaitForEndpointAsync(int attempts, int delayMs)
    {
        for (int i = 0; i < attempts; i++)
        {
            try
            {
                if (FindRenderEndpoint() is not null) return true;
            }
            catch (Exception) { }
            await Task.Delay(delayMs);
        }
        return false;
    }

    private static async Task TryRestartAudioServiceAsync()
    {
        try
        {
            using var restart = Process.Start(new ProcessStartInfo("cmd.exe",
                "/c net stop Audiosrv /y & net stop AudioEndpointBuilder /y & net start AudioEndpointBuilder & net start Audiosrv")
            {
                UseShellExecute = false,
                CreateNoWindow = true,
                WindowStyle = ProcessWindowStyle.Hidden
            });
            if (restart is not null) await restart.WaitForExitAsync();
        }
        catch (Exception) { }
    }

    private static async Task CleanupLegacyMttDriverAsync()
    {
        try
        {
            Guid classGuid = MediaClassGuid;
            nint infoSet = SetupDiGetClassDevsW(ref classGuid, null, 0, DigcfPresent);
            if (infoSet != InvalidHandleValue)
            {
                try
                {
                    var data = new SpDevInfoData { cbSize = (uint)Marshal.SizeOf<SpDevInfoData>() };
                    for (uint index = 0; SetupDiEnumDeviceInfo(infoSet, index, ref data); index++)
                    {
                        byte[] buf = new byte[1024];
                        if (SetupDiGetDeviceRegistryPropertyW(infoSet, ref data, SpdrpHardwareId, out _, buf, (uint)buf.Length, out uint req))
                        {
                            string text = Encoding.Unicode.GetString(buf, 0, (int)Math.Min(req, (uint)buf.Length));
                            if (text.Split('\0', StringSplitOptions.RemoveEmptyEntries)
                                .Any(id => id.Equals(LegacyHardwareId, StringComparison.OrdinalIgnoreCase)))
                            {
                                _ = SetupDiCallClassInstaller(DifRemove, infoSet, ref data);
                            }
                        }
                    }
                }
                finally
                {
                    SetupDiDestroyDeviceInfoList(infoSet);
                }
            }

            using var enumProc = Process.Start(new ProcessStartInfo("pnputil.exe", "/enum-drivers")
            {
                UseShellExecute = false,
                CreateNoWindow = true,
                RedirectStandardOutput = true,
                StandardOutputEncoding = Encoding.UTF8
            });
            if (enumProc is null) return;
            string output = await enumProc.StandardOutput.ReadToEndAsync();
            await enumProc.WaitForExitAsync();

            string? currentOem = null;
            foreach (string rawLine in output.Split('\n'))
            {
                string line = rawLine.Trim();
                int colon = line.IndexOf(':');
                if (colon < 0) continue;
                string value = line[(colon + 1)..].Trim();
                if (value.StartsWith("oem", StringComparison.OrdinalIgnoreCase) &&
                    value.EndsWith(".inf", StringComparison.OrdinalIgnoreCase))
                {
                    currentOem = value;
                }
                else if (currentOem is not null &&
                         value.Equals(LegacyInfFileName, StringComparison.OrdinalIgnoreCase))
                {
                    using var del = Process.Start(new ProcessStartInfo("pnputil.exe",
                        $"/delete-driver {currentOem} /uninstall /force")
                    {
                        UseShellExecute = false,
                        CreateNoWindow = true,
                        WindowStyle = ProcessWindowStyle.Hidden
                    });
                    if (del is not null) await del.WaitForExitAsync();
                    currentOem = null;
                }
            }
        }
        catch (Exception) { }
    }

    internal sealed class Session(string target) : IDisposable
    {
        private readonly WindowsAudioOutput.Session inner = new(target);
        public void Activate() => inner.Activate();
        public void Dispose() => inner.Dispose();
    }

    private static readonly nint InvalidHandleValue = new(-1);
    private const uint DigcfPresent = 0x00000002;
    private const uint SpdrpHardwareId = 0x00000001;
    private const uint DifRemove = 0x00000005;

    [StructLayout(LayoutKind.Sequential)]
    private struct SpDevInfoData
    {
        public uint cbSize;
        public Guid ClassGuid;
        public uint DevInst;
        public nint Reserved;
    }

    [DllImport("setupapi.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    private static extern nint SetupDiGetClassDevsW(ref Guid classGuid, string? enumerator, nint hwndParent, uint flags);

    [DllImport("setupapi.dll", SetLastError = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool SetupDiEnumDeviceInfo(nint deviceInfoSet, uint memberIndex, ref SpDevInfoData deviceInfoData);

    [DllImport("setupapi.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool SetupDiGetDeviceRegistryPropertyW(
        nint deviceInfoSet, ref SpDevInfoData deviceInfoData, uint property, out uint propertyRegDataType,
        byte[] propertyBuffer, uint propertyBufferSize, out uint requiredSize);

    [DllImport("setupapi.dll", SetLastError = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool SetupDiCallClassInstaller(uint installFunction, nint deviceInfoSet, ref SpDevInfoData deviceInfoData);

    [DllImport("setupapi.dll", SetLastError = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool SetupDiDestroyDeviceInfoList(nint deviceInfoSet);
}
