package ysmstep;

/**
 * 「标记音」驱动器：模型每次落地会播一声 {@code ysmstep:tick}，这里接收。
 *
 * 做三件事：
 *  1. 记下时刻，用相邻间隔的中位数算出一步多久 → 周期 = 步长 × 2
 *  2. 用我们自己的音色补一声真正的脚步（标记音本身是静音的）
 *  3. 标记音还热着的时候，压掉本地节拍器，免得一次落地响两下
 */
public final class MarkerBeat {

    private static final long[] GAPS = new long[8];
    private static int gapCount = 0;
    private static long lastMs = 0;
    /** 上上次的时刻：用来量"一个完整循环"（隔一次标记 = 一圈）。 */
    private static long prevMs = 0;
    /** 还有几 tick 算"刚收到过标记"，用来压制本地节拍器。 */
    private static int hotTicks = 0;
    /** 同 tick 重复推送的标记音计数（诊断用）。 */
    private static int dupCount = 0;
    /** 最近几次「一整圈」的时长，用于取中位数平滑。 */
    private static final long[] LOOPS = new long[8];
    private static int loopCount = 0;

    private MarkerBeat() {
    }

    /** 收到一次标记音。 */
    public static void onMarker() {
        long now = System.currentTimeMillis();
        int gapMs = 0;
        if (lastMs != 0) {
            long gap = now - lastMs;
            // 太短多半是同帧重复，太长说明中间漏了
            if (gap >= 120 && gap <= 3000) {
                GAPS[gapCount % GAPS.length] = gap;
                gapCount++;
                gapMs = (int) gap;
            }
        }

        // 同一 tick 里连发好几次的情况：记下来，别让它把周期带歪
        if (lastMs != 0 && now - lastMs < 60) {
            dupCount++;
            StepDebug.log("MARK-DUP gap=" + (now - lastMs) + "ms dup=" + dupCount);
            return;
        }

        StepConfig cfg = YsmClient.CONFIG;
        // 一圈 = 隔一次标记之间的时间。这样两脚间隔不均匀（不是正好半圈）也算得对，
        // 比"间隔 × 2"稳。
        if (prevMs != 0 && cfg.markerAuto) {
            long loop = now - prevMs;
            if (loop >= 300 && loop <= 6000) {
                LOOPS[loopCount % LOOPS.length] = loop;
                loopCount++;
                // 取最近几次的中位数：单次卡顿（800ms、1600ms）不会把周期带歪
                if (loopCount >= 3) {
                    double cycle = StepConfig.clamp(
                            median(LOOPS, Math.min(loopCount, LOOPS.length)) / 1000.0, 0.2, 4.0);
                    if (Math.abs(cycle - cfg.cycleSeconds) > 0.005) {
                        cfg.cycleSeconds = cycle;
                        cfg.save();
                    }
                }
            }
        }

        prevMs = lastMs;
        lastMs = now;
        hotTicks = 8;


        // 标记音 = 一步：喂给视角摇晃，否则镜头会左右弹
        YsmClient.TIMER.onExternalStep();

        // 标记音是静音的，真正的脚步声由这里补
        String msg = StepTimer.testStep();
        if (gapMs > 0) {
            StepHud.message(String.format("标记音 %dms → 周期 %.2fs", gapMs, cfg.cycleSeconds));
        } else {
            StepHud.message("标记音（再落一次就能量出周期）");
        }
        YsmClient.TIMER.stepFlash = 4;
        if (msg == null) {
            YsmStep.LOG.debug("[ysmstep] 标记音到达");
        }
    }

    /** 每 tick 递减热度。 */
    public static void tick() {
        if (hotTicks > 0) {
            hotTicks--;
        }
    }

    /**
     * 本地节拍器要不要让路。
     *
     * 只要还在持续收到标记音（2 秒内），就完全交给模型自己报点 ——
     * 不然两脚间隔 0.54 / 0.668 这种不均匀的情况下，本地节拍器会在中间多插一声。
     */
    public static boolean suppressMetronome() {
        return lastMs != 0 && (System.currentTimeMillis() - lastMs) < 2000;
    }

    public static void reset() {
        lastMs = 0;
        prevMs = 0;
        gapCount = 0;
        hotTicks = 0;
    }

    /** 给 HUD / 命令看的一句状态。 */
    public static String stateLine() {
        if (gapCount == 0) {
            return "标记音：还没收到（模型里没挂 ysmstep:tick）";
        }
        long med = median(GAPS, Math.min(gapCount, GAPS.length));
        return String.format("标记音：已收到 %d 次，一步约 %dms", gapCount, med);
    }

    /** 命令用：把最近的间隔和周期拼成一句话，省得每步写盘。 */
    public static String dump() {
        if (gapCount == 0) {
            return "还没收到标记音";
        }
        StringBuilder sb = new StringBuilder("最近间隔(ms): ");
        int n = Math.min(gapCount, GAPS.length);
        int start = gapCount - n;
        for (int i = 0; i < n; i++) {
            sb.append(GAPS[(start + i) % GAPS.length]).append(i == n - 1 ? "" : ", ");
        }
        sb.append("  周期=").append(String.format("%.3fs", YsmClient.CONFIG.cycleSeconds));
        sb.append("  重复=").append(dupCount);
        return sb.toString();
    }

    private static long median(long[] arr, int n) {
        if (n <= 0) {
            return 0;
        }
        long[] copy = new long[n];
        System.arraycopy(arr, 0, copy, 0, n);
        java.util.Arrays.sort(copy);
        return copy[n / 2];
    }
}
