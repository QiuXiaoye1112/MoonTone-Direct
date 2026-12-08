using System.IO.Compression;
using System.Security.Cryptography;
using NAudio.CoreAudioApi;

const string Cable = "cable";
const string Speakers = "speakers";
const string Headphones = "headphones";
const string Usb = "usb";

var checks = new (string Name, Action Run)[]
{
    (nameof(RestoresBothMediaRoles), RestoresBothMediaRoles),
    (nameof(AlreadyOnCable), AlreadyOnCable),
    (nameof(MissingOriginal), MissingOriginal),
    (nameof(ManualChange), ManualChange),
    (nameof(PartialSwitchFailure), PartialSwitchFailure),
    (nameof(PartialRestoreFailure), PartialRestoreFailure),
    (nameof(ExtractsOriginalDriverFiles), ExtractsOriginalDriverFiles),
    (nameof(RejectsModifiedDriverArchive), RejectsModifiedDriverArchive),
    (nameof(RejectsArchiveWithoutSetup), RejectsArchiveWithoutSetup),
    (nameof(SendVolumeRampsStereo), SendVolumeRampsStereo),
    (nameof(CableEndpointsRemainDistinct), CableEndpointsRemainDistinct),
    (nameof(VolumePacketsInteroperateWithAndroid), VolumePacketsInteroperateWithAndroid)
};
foreach (var (name, run) in checks)
{
    run();
    Console.WriteLine($"PASS {name}");
}

if (args is [string driverArchive, string expectedHash])
{
    var staging = Directory.CreateTempSubdirectory("MoonTone-official-driver-test-");
    try
    {
        string setup = VbCableInstaller.Unpack(driverArchive, expectedHash, staging.FullName);
        using var input = File.OpenRead(setup);
        Check(input.ReadByte() == 'M' && input.ReadByte() == 'Z', "Official Windows installer extracted");
        Check(File.Exists(Path.Combine(staging.FullName, "vbMmeCable64_win10.inf")), "Official driver INF extracted");
        Console.WriteLine("PASS StagesOfficialVbCablePackage");
    }
    finally { staging.Delete(recursive: true); }
}

void RestoresBothMediaRoles()
{
    var defaults = Defaults();
    var route = Route(defaults);
    route.Activate();
    Check(defaults[Role.Console] == Cable && defaults[Role.Multimedia] == Cable, "Media roles switched");
    Check(defaults[Role.Communications] == Usb, "Communications retained");
    route.Restore();
    Check(defaults[Role.Console] == Speakers && defaults[Role.Multimedia] == Headphones, "Originals restored");
}

void AlreadyOnCable()
{
    var defaults = Defaults();
    defaults[Role.Console] = Cable;
    defaults[Role.Multimedia] = Cable;
    var route = Route(defaults, (_, _) => throw new Exception("Unexpected output change"));
    route.Activate();
    route.Restore();
}

void MissingOriginal()
{
    var defaults = Defaults();
    defaults.Remove(Role.Multimedia);
    var route = Route(defaults, (_, _) => throw new Exception("Unexpected output change"));
    Throws<InvalidOperationException>(route.Activate);
    route.Restore();
}

void ManualChange()
{
    var defaults = Defaults();
    var route = Route(defaults);
    route.Activate();
    defaults[Role.Console] = Usb;
    route.Restore();
    Check(defaults[Role.Console] == Usb && defaults[Role.Multimedia] == Headphones, "Manual output retained");
}

void PartialSwitchFailure()
{
    var defaults = Defaults();
    var route = Route(defaults, (role, id) =>
    {
        defaults[role] = id;
        if (role == Role.Multimedia && id == Cable) throw new IOException("Switch failed after setting multimedia output");
    });
    Throws<IOException>(route.Activate);
    route.Restore();
    Check(defaults[Role.Console] == Speakers && defaults[Role.Multimedia] == Headphones, "Partial switch undone");
}

void PartialRestoreFailure()
{
    var defaults = Defaults();
    var route = Route(defaults, (role, id) =>
    {
        if (id == Speakers) throw new IOException("Original device is unplugged");
        defaults[role] = id;
    });
    route.Activate();
    Throws<AggregateException>(route.Restore);
    Check(defaults[Role.Multimedia] == Headphones, "Restored other role despite one failure");
}

void ExtractsOriginalDriverFiles()
{
    WithDriverArchive(includeSetup: true, (archive, hash, stage) =>
    {
        string setup = VbCableInstaller.Unpack(archive, hash, stage);
        Check(File.ReadAllText(setup) == "setup fixture", "Setup extracted");
        Check(File.ReadAllText(Path.Combine(stage, "driver.inf")) == "driver fixture", "Driver companion extracted");
    });
}

void RejectsModifiedDriverArchive()
{
    WithDriverArchive(includeSetup: true, (archive, hash, stage) =>
    {
        File.AppendAllText(archive, "modified");
        Throws<InvalidDataException>(() => VbCableInstaller.Unpack(archive, hash, stage));
        Check(!Directory.Exists(stage), "Hash checked before extraction");
    });
}

void RejectsArchiveWithoutSetup()
{
    WithDriverArchive(includeSetup: false, (archive, hash, stage) =>
    {
        Throws<InvalidDataException>(() => VbCableInstaller.Unpack(archive, hash, stage));
        Check(!Directory.Exists(stage), "Setup checked before extraction");
    });
}

void SendVolumeRampsStereo()
{
    var volume = new SendVolume();
    short[] samples = [12000, -12000, 12000, -12000];
    Check(volume.Apply(samples, 1) == 1 && samples.SequenceEqual(new short[] { 12000, -12000, 12000, -12000 }), "Full volume leaves PCM intact");
    volume.Percent = 50;
    float gain = volume.Apply(samples, 1);
    Check(gain == 0.5f && samples.SequenceEqual(new short[] { 9000, -9000, 6000, -6000 }), "Both channels ramp together");
    volume.Percent = -1;
    samples = [12000, -12000, 12000, -12000];
    gain = volume.Apply(samples, gain);
    Check(gain == 0 && samples.SequenceEqual(new short[] { 3000, -3000, 0, 0 }), "Mute ramps to zero");
    samples = [12000, -12000, 12000, -12000];
    volume.Apply(samples, gain);
    Check(samples.All(value => value == 0), "Muted packets stay silent");
    volume.Percent = 120;
    Check(volume.Gain == 1, "Volume never boosts above unity");
}

void CableEndpointsRemainDistinct()
{
    const string Adapter = "VB-Audio Virtual Cable";
    const string Stereo = "CABLE Input";
    const string Extra = "CABLE In 16 Ch";
    Check(WindowsAudioOutput.MatchesCableEndpoint($"2- {Extra} (3- {Adapter})", Extra), "Extra endpoint matches numbered instances");
    Check(WindowsAudioOutput.MatchesCableEndpoint($"CABLE In 16ch ({Adapter})", "CABLE In 16ch"), "Compact 16ch endpoint matches");
    Check(!WindowsAudioOutput.MatchesCableEndpoint($"{Stereo} ({Adapter})", Extra), "Required stereo output is never hidden");
    Check(!WindowsAudioOutput.MatchesCableEndpoint($"{Extra} (Other Device)", Extra), "Other audio drivers are never hidden");
    Check(WindowsAudioOutput.MatchesRenamedCable($"MoonTone Direct ({Adapter})", null, Adapter), "App-named output is detected");
    Check(WindowsAudioOutput.MatchesRenamedCable($"MoonTone Audio ({Adapter})", null, Adapter), "Renamed output is detected");
    Check(WindowsAudioOutput.MatchesRenamedCable("MoonTone Audio", "MoonTone Audio", Adapter), "Short renamed output is detected");
    Check(!WindowsAudioOutput.MatchesRenamedCable("MoonTone Audio", null, "Other Device"), "Namesakes are ignored");
}

void VolumePacketsInteroperateWithAndroid()
{
    byte[] key = Enumerable.Range(0, 32).Select(value => (byte)value).ToArray();
    using var packets = new PacketProtector(key, key[..16]);
    Span<byte> output = stackalloc byte[1200];
    byte[] request = Convert.FromHexString("4d545731000102030405060708090a0b0c0d0e0f000000097fbc8440c39c0241697c5f787742074ec380dc8e6b");
    Check(packets.ReadVolumeRequest(request, 0) is null, "Rejects commands before volume has been advertised");
    int size = 0;
    for (int i = 0; i <= 9; i++) size = packets.SealVolume(65, 0, output);
    Check(output[..size].SequenceEqual(Convert.FromHexString("4d545631000102030405060708090a0b0c0d0e0f000000096697ac94901f45128086723af072cfa32a2d6cc904")),
        "Windows sends the same status packet Android opens");
    Check(packets.ReadVolumeRequest(request, 0) == new PacketProtector.VolumeRequest(3, 47),
        "Windows opens the same command Android sends");
    size = packets.SealVolume(47, 3, output);
    Check(size == 45, "Acknowledged state uses the same packet shape");
    Check(packets.ReadVolumeRequest(request, 3) is null, "Replay does not apply the same command twice");
    var tampered = (byte[])request.Clone();
    tampered[^1] ^= 1;
    Check(packets.ReadVolumeRequest(tampered, 0) is null, "Tampered command never reaches the endpoint");
    for (int i = 0; i < 7; i++) packets.SealVolume(47, 3, output);
    Check(packets.ReadVolumeRequest(request, 0) is null, "Rejects commands against expired status packets");

    size = packets.SealControl([1, 77, 97, 99], output);
    Check(output[..size].SequenceEqual(Convert.FromHexString("4d544331000102030405060708090a0b0c0d0e0f00000000521c9436170337bba2cb78739fb4000f400a0f49")),
        "Membership announcements keep their wire format");
    var confirm = Convert.FromHexString("4d544131000102030405060708090a0b0c0d0e0f000000000b42741294a1e4b3e0f6a60da54309ed55");
    Check(packets.Confirm(confirm) && !packets.Confirm(confirm), "Android confirmation works once");
}

static void WithDriverArchive(bool includeSetup, Action<string, string, string> run)
{
    var workspace = Directory.CreateTempSubdirectory("MoonTone-driver-test-");
    try
    {
        string bundle = Path.Combine(workspace.FullName, "driver.zip");
        using (var archive = ZipFile.Open(bundle, ZipArchiveMode.Create))
        {
            if (includeSetup) WriteEntry(archive, "VBCABLE_Setup_x64.exe", "setup fixture");
            WriteEntry(archive, "driver.inf", "driver fixture");
        }
        string hash = Convert.ToHexString(SHA256.HashData(File.ReadAllBytes(bundle)));
        run(bundle, hash, Path.Combine(workspace.FullName, "staged"));
    }
    finally { workspace.Delete(recursive: true); }
}

static void WriteEntry(ZipArchive archive, string name, string text)
{
    using var writer = new StreamWriter(archive.CreateEntry(name).Open());
    writer.Write(text);
}

static Dictionary<Role, string> Defaults() => new()
{
    [Role.Console] = Speakers,
    [Role.Multimedia] = Headphones,
    [Role.Communications] = Usb
};

static PlaybackRoute Route(Dictionary<Role, string> defaults, Action<Role, string>? change = null) =>
    new(Cable, defaults.GetValueOrDefault, change ?? ((role, id) => defaults[role] = id));

static void Check(bool valid, string context)
{
    if (!valid) throw new InvalidOperationException(context);
}

static void Throws<T>(Action action) where T : Exception
{
    try { action(); }
    catch (T) { return; }
    throw new InvalidOperationException($"Expected {typeof(T).Name}");
}
