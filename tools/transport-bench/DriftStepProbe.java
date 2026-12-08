import com.halo.moontone.multi.StereoDriftBuffer;

final class DriftStepProbe {
    private static void measure(int queueMs) {
        int[] sourceFrame = {0};
        var drift = new StereoDriftBuffer(() -> {
            var pcm = new short[960];
            for (int i = 0; i < pcm.length; i += 2) {
                int n = sourceFrame[0]++;
                pcm[i] = (short)n;
                pcm[i + 1] = (short)(12000 * Math.sin(2 * Math.PI * 5100 * n / 48000));
            }
            return pcm;
        });
        var out = new short[480];
        int inserts = 0;
        int drops = 0;
        int maxToneStep = 0;
        int lastIndex = -1;
        int lastSample = 0;
        for (int block = 0; block < 125; block++) {
            drift.updateAdjustment(queueMs, 470);
            if (!drift.read(out)) throw new AssertionError("Missing PCM");
            for (int i = 0; i < out.length; i += 2) {
                int index = out[i];
                int sample = out[i + 1];
                if (index == lastIndex) inserts++;
                if (index > lastIndex + 1) drops += index - lastIndex - 1;
                if (lastIndex >= 0) maxToneStep = Math.max(maxToneStep, Math.abs(sample - lastSample));
                lastIndex = index;
                lastSample = sample;
            }
        }
        System.out.printf("queue=%dms inserted=%d dropped=%d max 5.1kHz sample step=%d%n",
            queueMs, inserts, drops, maxToneStep);
    }

    public static void main(String[] args) {
        measure(470);
        measure(430);
        measure(500);
    }
}
