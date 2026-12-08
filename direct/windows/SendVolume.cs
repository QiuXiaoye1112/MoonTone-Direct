internal sealed class SendVolume
{
    private int percent = 100;

    public int Percent
    {
        get => Volatile.Read(ref percent);
        set => Volatile.Write(ref percent, Math.Clamp(value, 0, 100));
    }

    public float Gain => Percent / 100f;

    // The sender fades over one stereo Opus frame without changing the capture device volume.
    public float Apply(Span<short> pcm, float previous)
    {
        float next = Gain;
        if (previous == 1 && next == 1) return next;
        float step = (next - previous) / (pcm.Length / 2);
        for (int offset = 0; offset < pcm.Length; offset += 2)
        {
            float level = previous + step * (offset / 2 + 1);
            pcm[offset] = (short)(pcm[offset] * level);
            pcm[offset + 1] = (short)(pcm[offset + 1] * level);
        }
        return next;
    }
}
