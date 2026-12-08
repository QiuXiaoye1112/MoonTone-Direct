using NAudio.CoreAudioApi;

internal sealed class PlaybackRoute(string target, Func<Role, string?> current, Action<Role, string> change)
{
    private static readonly Role[] MediaRoles = [Role.Console, Role.Multimedia];
    private readonly Dictionary<Role, string> originals = new();

    public void Activate()
    {
        // Snapshot both defaults before changing either of them.
        var defaults = MediaRoles.Select(role => (Role: role, Endpoint: current(role)
            ?? throw new InvalidOperationException("请先在 Windows 声音设置中选择播放设备。"))).ToArray();
        foreach (var (role, previous) in defaults)
        {
            if (previous != target) originals.Add(role, previous);
        }

        foreach (Role role in originals.Keys)
        {
            if (current(role) != target) change(role, target);
            if (current(role) != target) throw new InvalidOperationException("Windows 未将输出切换到 VB-CABLE。");
        }
    }

    public void Restore()
    {
        List<Exception> errors = new();
        foreach (var (role, previous) in originals)
        {
            try
            {
                // Respect a headphone connection or an output the user selected during the session.
                if (current(role) != target) continue;
                change(role, previous);
                if (current(role) != previous) throw new InvalidOperationException("Windows 未恢复原输出设备。");
            }
            catch (Exception error)
            {
                errors.Add(error);
            }
        }
        originals.Clear();
        if (errors.Count != 0)
            throw new AggregateException("无法恢复原输出，请在 Windows 声音设置中选择扬声器或耳机。", errors);
    }
}
