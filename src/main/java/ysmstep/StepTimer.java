package ysmstep;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 节拍器本体：玩家在跑动时按周期播一声脚步。
 *
 * 0.5.4 起用「周期内位置」调度：
 *   周期是动画的一个循环（默认 1.0s），两拍落点由配置 beatA / beatB 决定
 *   （默认 0.5 / 1.0，也就是均分两半）。
 *   phase 每 tick 前进 1/T（T = 周期 tick 数），跨过 beatA / beatB 就响一声。
 *   这样两拍可以不等距（比如 0.21s / 0.75s 那种模型）。
 *
 * 视角摇晃用同一个相位：Bob.setSteps(拍序号 + 当前 interval 内进度)，
 * 所以声音、镜头、面板上的游标是同一个钟，不会各走各的。
 *
 * 标记音（模型自带 ysmstep:tick 关键帧）到达时，不另起一套时钟，只把 beat 计数和
 * 锚点挪到当前 phase —— 两套时钟之间没有切换，也就没有切换时的相位跳变。
 *
 * 老规则保留：
 * · 过坎时 onGround 抖一帧：空中不推进、4 tick 内的抖动不清相位
 * · 空中不发声也不推进，落地后接着走原来的拍子
 */
public class StepTimer {

    /** 一次抖动最多容忍几 tick 不清相位。 */
    private static final int GRACE_TICKS = 4;

    /** 周期内位置（0..1）。 */
    private double phase = 0.0;
    /** 自起步以来过了多少拍（相位整数部分）。 */
    private int beatIndex = 0;
    /** 上一拍 / 下一拍在周期里的位置。 */
    private double lastBeat = 0.5;
    private double nextBeat = 0.5;
    /** 下一拍是 A 吗（A = 半步，B = 一步）。 */
    private boolean nextIsA = true;

    private boolean wasMoving = false;
    private int idleTicks = 0;
    private int tickCount = 0;
    /** 上一枚标记音落在周期里的位置；-1 = 这一段还没收到过。 */
    private double lastMarkerPhase = -1.0;

    /** 上一次算出的周期（tick），停下后沿用。 */
    private double cycleTicksNow = 20.0;

    /** HUD 闪点用：每响一声设成 4，然后慢慢减。 */
    public int stepFlash = 0;

    /** 0.5.3：面板打开期间把节拍器静音，改由玩家按键试听。 */
    public static boolean muted = false;

    // 给 HUD / 调试看的最近一帧状态
    public double dbgAcc = 0.0;
    public double dbgInterval = 0.0;
    public double dbgSpeed = 0.0;
    public boolean dbgOnGround = false;
    public boolean dbgMoving = false;
    public int dbgSteps = 0;
    public String dbgLast = "";

    public void reset() {
        phase = 0.0;
        beatIndex = 0;
        wasMoving = false;
        idleTicks = 0;
        cycleTicksNow = 20.0;
        lastMarkerPhase = -1.0;
        rememberBeats(20.0, true);
        phase = lastBeat;
        Bob.reset();
    }

    public void tick() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null || mc.isPaused()) {
            return;
        }
        Bob.beginTick();
        if (stepFlash > 0) {
            stepFlash--;
        }
        MarkerBeat.tick();
        tickCount++;

        StepConfig cfg = YsmClient.CONFIG;
        double hs = Math.sqrt(p.getDeltaMovement().x * p.getDeltaMovement().x
                + p.getDeltaMovement().z * p.getDeltaMovement().z);
        dbgSpeed = hs;
        dbgOnGround = p.onGround();

        boolean active = cfg.enabled && wantsToWalk(p, hs);
        dbgMoving = active && p.onGround();

        if (!active) {
            // 停下来超过 GRACE_TICKS 才算真的停：下一段起步从模型循环的起点重新开始
            if (++idleTicks > GRACE_TICKS) {
                phase = 0.0;
                beatIndex = 0;
                wasMoving = false;
                lastMarkerPhase = -1.0;
                rememberBeats(cycleTicksNow, true);
                // 停在上一拍的位置：下一段起步时摇晃相位从 0 开始，不会跳
                phase = lastBeat;
            }
            publishPhase();
            heartbeat(p);
            return;
        }
        idleTicks = 0;

        if (!p.onGround()) {
            // 空中：不推进也不清零（跳过坑、跳一下都不会打破拍子）
            publishPhase();
            heartbeat(p);
            return;
        }

        double cycle = cycleTicks(p, hs);
        cycleTicksNow = cycle;
        if (!wasMoving) {
            phase = 0.0;
            beatIndex = 0;
            wasMoving = true;
            lastMarkerPhase = -1.0;
            rememberBeats(cycle, true);
            // 从上一拍起步：摇晃相位从 0 开始，第一声在下一拍
            phase = lastBeat;
        }

        double prev = phase;
        phase += 1.0 / Math.max(1.0, cycle);
        boolean wrapped = phase >= 1.0;
        if (wrapped) {
            phase -= 1.0;
        }

        // 跨过拍位：数拍、推进摇晃相位。标记音在响的时候不重复出声，但节拍照常推进，
        // 这样相机相位是连续的（不会因为"标记音接管"而冻住）。
        if (crossed(prev, phase, wrapped, nextBeat, cycle)) {
            boolean wasA = nextIsA;
            nextIsA = !wasA;
            lastBeat = nextBeat;
            beatIndex++;
            nextBeat = beatPos(wasA ? cfg.beatB : cfg.beatA, cycle);
            if (!muted && !MarkerBeat.suppressMetronome()) {
                emit(p, modeFor(p));
            }
        }

        dbgInterval = forward(lastBeat, nextBeat) * cycle;
        dbgAcc = forward(lastBeat, phase) * cycle;
        publishPhase();
        heartbeat(p);
    }

    /**
     * 标记音到了 = 模型报了一次真实落地。
     *
     * 不另起时钟：用相邻两次报点之间的相位差，把两拍落点（beatA / beatB）学成
     * 模型实际的落地位置。之后调度器就踩在这两个位置上；相机相位全程连续，
     * 没有"标记时钟 ↔ 节拍时钟"切换时的跳变。
     */
    public void onExternalStep() {
        StepConfig cfg = YsmClient.CONFIG;
        if (!cfg.markerAuto) {
            lastMarkerPhase = phase;
            return;
        }
        if (lastMarkerPhase >= 0.0) {
            double a = lastMarkerPhase;
            double b = phase;
            if (a > b) {
                double t = a;
                a = b;
                b = t;
            }
            if (b - a >= 0.05
                    && (Math.abs(cfg.beatA - a) > 0.004 || Math.abs(cfg.beatB - b) > 0.004)) {
                cfg.beatA = a;
                cfg.beatB = b;
                cfg.save();
            }
        }
        lastMarkerPhase = phase;
    }

    /** 周期内位置（0..1），面板画游标用。 */
    public double phase() {
        return phase;
    }

    /** 每步的相位（整数 = 第几拍，小数 = 这一拍走了多少）。 */
    private void publishPhase() {
        double interval = forward(lastBeat, nextBeat);
        double within = interval > 1.0e-4 ? forward(lastBeat, phase) / interval : 0.0;
        if (within < 0.0) {
            within = 0.0;
        } else if (within > 1.0) {
            within = 1.0;
        }
        Bob.setSteps(beatIndex + within);
    }

    /** 起步 / 重置后把两拍的位置排好。 */
    private void rememberBeats(double cycle, boolean startAtA) {
        StepConfig cfg = YsmClient.CONFIG;
        double a = beatPos(cfg.beatA, cycle);
        double b = beatPos(cfg.beatB, cycle);
        if (startAtA) {
            nextIsA = true;
            nextBeat = a;
            lastBeat = b;
        } else {
            nextIsA = false;
            nextBeat = b;
            lastBeat = a;
        }
    }

    /** 两拍在周期里的位置（已加相位偏移，落在 0..1）。 */
    private double beatPos(double frac, double cycle) {
        double off = YsmClient.CONFIG.offsetSeconds * 20.0 / Math.max(1.0, cycle);
        double pos = frac - off;
        pos -= Math.floor(pos);
        return pos;
    }

    /** 从 from 往前走到 to 的距离（0..1，允许绕圈）。 */
    private static double forward(double from, double to) {
        double d = to - from;
        d -= Math.floor(d);
        return d;
    }

    /** 这一 tick 有没有跨过 pos。 */
    private static boolean crossed(double prev, double now, boolean wrapped, double pos, double cycle) {
        if (cycle < 2.0) {
            return false;
        }
        if (!wrapped) {
            return prev < pos && pos <= now;
        }
        return pos > prev || pos <= now;
    }

    private void heartbeat(LocalPlayer p) {
        if (!YsmClient.CONFIG.debug || tickCount % 10 != 0) {
            return;
        }
        StepDebug.log(String.format(
                "t=%d en=%b og=%b hs=%.3f moving=%b phase=%.3f beat=%d acc=%.2f iv=%.2f steps=%d pose=%s",
                tickCount, YsmClient.CONFIG.enabled, p.onGround(), dbgSpeed, dbgMoving,
                phase, beatIndex, dbgAcc, dbgInterval, dbgSteps, p.getPose()));
    }

    /** 想不想走（不看 onGround：空中也算在走，只是不发声）。 */
    public static boolean wantsToWalk(LocalPlayer p, double horizontalSpeed) {
        return horizontalSpeed > 0.02
                && !p.isPassenger()
                && !p.isInWater()
                && !p.isSwimming()
                && !p.isFallFlying()
                && !p.isSpectator();
    }

    /** 当前状态的一个完整周期（tick，一个循环 = 两步）。 */
    private double cycleTicks(LocalPlayer p, double hs) {
        double cycle = cycleTicks(p);
        double T = cycle * 20.0;
        if (YsmClient.CONFIG.speedFollow > 0) {
            double scale = 1.0 + YsmClient.CONFIG.speedFollow * (hs / StepConfig.WALK_SPEED_REF - 1.0);
            scale = Math.max(0.4, scale);
            T /= scale;
        }
        return Math.max(2.0, T);
    }

    private double cycleTicks(LocalPlayer p) {
        StepConfig cfg = YsmClient.CONFIG;
        double cycle = cfg.cycleSeconds;
        if (p.isSprinting()) {
            cycle *= cfg.runFactor;
        } else if (p.isShiftKeyDown()) {
            cycle *= cfg.sneakFactor;
        }
        return Math.max(0.1, cycle);
    }

    /** 当前状态该用哪种发声方式。 */
    public static Mode modeFor(LocalPlayer p) {
        StepConfig c = YsmClient.CONFIG;
        if (p.isSprinting()) {
            return Mode.parse(c.runMode);
        }
        if (p.isShiftKeyDown()) {
            return Mode.parse(c.sneakMode);
        }
        return Mode.parse(c.walkMode);
    }

    /** 一拍。 */
    private void emit(LocalPlayer p, Mode mode) {
        switch (mode) {
            case NONE -> {
                dbgSteps++;
                dbgLast = "静音（这个姿态不出声）";
                logBeat(p, "NONE");
                stepFlash = 4;
            }
            case WIND -> {
                dbgSteps++;
                p.playSound(SoundEvents.ELYTRA_FLYING, 0.20F * (float) YsmClient.CONFIG.volume, 0.9F);
                dbgLast = "风声 item.elytra.flying";
                logBeat(p, "WIND");
                stepFlash = 4;
            }
            case FLAP -> {
                dbgSteps++;
                p.playSound(SoundEvents.PHANTOM_FLAP, 0.25F * (float) YsmClient.CONFIG.volume, 1.0F);
                dbgLast = "拍翅 entity.phantom.flap";
                logBeat(p, "FLAP");
                stepFlash = 4;
            }
            case SOFT -> {
                dbgSteps++;
                SoundType wool = SoundType.WOOL;
                p.playSound(wool.getStepSound(), wool.getVolume() * 0.15F * (float) YsmClient.CONFIG.volume, wool.getPitch());
                dbgLast = "软脚 " + wool.getStepSound().getLocation();
                logBeat(p, "SOFT");
                stepFlash = 4;
            }
            default -> playStep(p);
        }
    }

    private void logBeat(LocalPlayer p, String tag) {
        if (YsmClient.CONFIG.debug && dbgSteps <= 200) {
            StepDebug.log("STEP #" + dbgSteps + " " + tag + " hs=" + String.format("%.3f", dbgSpeed));
        }
    }

    private void playStep(LocalPlayer p) {
        dbgSteps++;
        // 装了 Presence Footsteps：时机交给我们、声音交给它
        if (PFCompat.handoff()) {
            dbgLast = "PF 出声";
            logBeat(p, "PF");
            stepFlash = 4;
            return;
        }
        // 和原版 Entity#playStepSound 完全同一条路：Entity#playSound
        BlockPos pos = p.getOnPos();
        BlockState state = p.level().getBlockState(pos);
        SoundType type = state.getSoundType(p.level(), pos, p);
        SoundEvent sound = type.getStepSound();
        float volume = type.getVolume() * 0.15F * (float) YsmClient.CONFIG.volume;
        float pitch = type.getPitch();
        dbgLast = String.format("pos=%s block=%s sound=%s vol=%.3f pitch=%.2f",
                pos, state.getBlock().toString(), sound.getLocation(), volume, pitch);

        p.playSound(sound, volume, pitch);

        if (YsmClient.CONFIG.debug && dbgSteps <= 200) {
            StepDebug.log("STEP #" + dbgSteps + " STEP " + dbgLast
                    + " sprint=" + p.isSprinting() + " sneak=" + p.isShiftKeyDown()
                    + " hs=" + String.format("%.3f", dbgSpeed));
        }
        stepFlash = 4;
    }

    /** 从配置里拿出一句话给 HUD 用。 */
    public static String stateLine() {
        StepConfig c = YsmClient.CONFIG;
        String pf = PFCompat.gateState();
        String modes = "";
        if (!"step".equals(c.walkMode) || !"step".equals(c.runMode) || !"step".equals(c.sneakMode)) {
            modes = String.format(" 走=%s 跑=%s 潜=%s", c.walkMode, c.runMode, c.sneakMode);
        }
        return String.format("YSM脚步 %s 周期 %.3fs(一步%.3fs) 拍位 %.0f%%/%.0f%% 跑x%.2f 跟随%.0f%%%s%s",
                c.enabled ? "开" : "关", c.cycleSeconds, c.cycleSeconds / 2,
                c.beatA * 100, c.beatB * 100, c.runFactor, c.speedFollow * 100, modes, pf);
    }

    /** 实时状态行（HUD 第二行）。 */
    public String liveLine() {
        return String.format("%s phase %.2f beat %d acc %.2f/%.2f og=%s hs=%.3f mov=%s steps=%d",
                stepFlash > 0 ? "●" : "○", phase, beatIndex, dbgAcc, dbgInterval,
                dbgOnGround ? "1" : "0", dbgSpeed, dbgMoving ? "1" : "0", dbgSteps);
    }

    /** /ysmstep test：不管条件，立刻响一声，并返回解析结果。 */
    public static String testStep() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null) {
            return "没有玩家";
        }
        BlockPos pos = p.getOnPos();
        BlockState state = p.level().getBlockState(pos);
        SoundType type = state.getSoundType(p.level(), pos, p);
        SoundEvent sound = type.getStepSound();
        float volume = type.getVolume() * 0.15F * (float) YsmClient.CONFIG.volume;
        p.playSound(sound, volume, type.getPitch());
        String msg = String.format("test: block=%s sound=%s vol=%.3f pos=%s",
                state.getBlock().toString(), sound.getLocation(), volume, pos);
        StepDebug.log("TEST " + msg);
        return msg;
    }
}
