using System.Diagnostics;
using System.IO.Compression;
using System.Reflection;
using System.Security.Cryptography;
using System.Security.Principal;
using NAudio.CoreAudioApi;

internal static class VbCableInstaller
{
    private const string SetupFileName = "VBCABLE_Setup_x64.exe";
    internal const string SilentInstallArgs = "-i -h";
    internal const string SilentUninstallArgs = "-u -h";

    private static string ArchivePath => Path.Combine(AppContext.BaseDirectory, "drivers", Metadata("VbCableArchive"));

    public static bool IsBundled => File.Exists(ArchivePath);

    private static bool IsAdministrator()
    {
        if (!OperatingSystem.IsWindows()) return false;
        using var identity = WindowsIdentity.GetCurrent();
        return new WindowsPrincipal(identity).IsInRole(WindowsBuiltInRole.Administrator);
    }

    public static async Task<bool> InstallSilentAsync()
    {
        if (WindowsAudioOutput.FindCable() is not null ||
            WindowsAudioOutput.FindCable(DeviceState.Disabled) is not null)
        {
            TryHideExtraOutput();
            return false;
        }
        if (!IsBundled) throw new FileNotFoundException("未找到内置虚拟声卡驱动包。", ArchivePath);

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

        int exitCode = await RunSilentSetupAsync(SilentInstallArgs);
        if (exitCode != 0 && exitCode != 3010)
            throw new InvalidOperationException($"虚拟声卡安装失败（退出码 {exitCode}）。");

        if (await WaitForCableAsync(attempts: 8, delayMs: 250))
        {
            TryHideExtraOutput();
            return false;
        }

        await TryRestartAudioServiceAsync();

        if (await WaitForCableAsync(attempts: 20, delayMs: 300))
        {
            TryHideExtraOutput();
            return false;
        }
        return true;
    }

    public static async Task UninstallSilentAsync()
    {
        if (!IsBundled) return;
        await RunSilentSetupAsync(SilentUninstallArgs);
    }

    internal static void TryHideExtraOutput() => WindowsAudioOutput.TryConfigureVirtualAudio();

    private static async Task<bool> WaitForCableAsync(int attempts, int delayMs)
    {
        for (int i = 0; i < attempts; i++)
        {
            try
            {
                if (WindowsAudioOutput.FindCable() is not null) return true;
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

    private static async Task<int> RunSilentSetupAsync(string arguments)
    {
        var staging = Directory.CreateTempSubdirectory("MoonTone-AudioDriver-");
        try
        {
            string setup = await Task.Run(() => Unpack(ArchivePath, Metadata("VbCableSha256"), staging.FullName));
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

    internal static string Unpack(string archivePath, string expectedHash, string stagingDirectory)
    {
        using var source = File.OpenRead(archivePath);
        string actualHash = Convert.ToHexString(SHA256.HashData(source));
        if (!string.Equals(actualHash, expectedHash, StringComparison.OrdinalIgnoreCase))
            throw new InvalidDataException("虚拟声卡驱动包校验失败，请重新安装 MoonTone Direct。");

        source.Position = 0;
        using var archive = new ZipArchive(source, ZipArchiveMode.Read);
        if (archive.GetEntry(SetupFileName) is null)
            throw new InvalidDataException("驱动包不完整。");
        archive.ExtractToDirectory(stagingDirectory);
        return Path.Combine(stagingDirectory, SetupFileName);
    }

    private static string Metadata(string name) => typeof(VbCableInstaller).Assembly
        .GetCustomAttributes<AssemblyMetadataAttribute>().Single(item => item.Key == name).Value!;
}
