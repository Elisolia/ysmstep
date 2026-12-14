package ysmstep;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.fml.ModList;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/**
 * 与 Presence Footsteps (NeoForge) 的对接。
 *
 * 有两条路，运行时自动选：
 *
 * 1) 官方接口（PF 2026-11 起的 FootstepTimingEvent）
 *    平时 setCanceled(true) 压掉自动脚步；到我们的节拍点 requestStep() 强制踩一步。
 *    这是 PF 作者提供的支持路径，不再依赖内部方法名。
 *
 * 2) mixin 闸门（旧版 PF，没有上面的事件）
 *    平时把 simulateFootsteps 拦掉，到节拍点放行一帧 —— PF 自己攒的距离刚好跨过阈值。
 *
 * 只拦「归我们管」的玩家：本地玩家，以及带着档案的其他玩家。生物和别人原样。
 */
public final class PFCompat {

    /** PF 的 modid。 */
    public static final String PF_MODID = "presencefootsteps";

    /** 官方事件类名（运行时探测，不硬依赖）。 */
    private static final String API_EVENT = "eu.ha3.presencefootsteps.api.FootstepTimingEvent";

    private static boolean present = false;
    /** PF 里有没有官方节拍事件类。 */
    private static boolean apiPresent = false;
    /** 官方事件已注册、正在用。 */
    private static boolean useEvent = false;

    /** 旧路：每个玩家还剩几帧放行。 */
    private static final Map<UUID, Integer> allowFrames = new HashMap<>();
    /** 新路：等下一次 PF 事件时为这个玩家 requestStep。值是 gameTime。 */
    private static final Map<UUID, Long> pendingBeat = new HashMap<>();
    /** 闸门有没有真的被调用过（mixin 打上了没）。 */
    private static boolean gateSeen = false;

    private PFCompat() {
    }

    /** 启动时调一次。 */
    public static void detect() {
        present = ModList.get().isLoaded(PF_MODID);
        if (present) {
            apiPresent = classExists(API_EVENT);
            YsmStep.LOG.info("[ysmstep] 检测到 Presence Footsteps（{}），脚步时机交给它",
                    apiPresent ? "新版，有 FootstepTimingEvent" : "旧版，走 mixin 闸门");
        }
    }

    public static boolean present() {
        return present;
    }

    /** PF 里有没有官方节拍事件。 */
    public static boolean apiPresent() {
        return apiPresent;
    }

    /** 官方事件是否已经接上（没接上就继续用 mixin 闸门）。 */
    public static void markEventInstalled(boolean ok) {
        useEvent = ok && apiPresent;
    }

    /** 现在是"我们定时机、PF 出声"吗。 */
    public static boolean active() {
        return present && YsmClient.CONFIG.pfCompat && YsmClient.CONFIG.enabled;
    }

    /** 本地玩家的节拍点。 */
    public static boolean handoff() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return false;
        }
        return handoff(mc.player.getUUID());
    }

    /** 某个玩家的节拍点（本地玩家或带档案的别人）。 */
    public static boolean handoff(UUID id) {
        if (!active()) {
            return false;
        }
        if (useEvent) {
            pendingBeat.put(id, gameTime());
            return true;
        }
        // 旧路：放行 2 帧，不怕监听器先后顺序，多放的那帧距离差≈0，PF 自己不会出声
        allowFrames.put(id, 2);
        return true;
    }

    /**
     * 官方事件路径：这个实体这一 tick 要不要 requestStep。
     * 只消费一次；超过 2 tick 的旧请求视作过期（PF 没模拟到它）。
     */
    public static boolean consumeBeat(UUID id) {
        Long at = pendingBeat.remove(id);
        if (at == null) {
            return false;
        }
        return gameTime() - at <= 2;
    }

    /** 这个实体归不归我们管（官方事件路径用）。 */
    public static boolean managed(LivingEntity entity) {
        if (!active() || entity == null) {
            return false;
        }
        return tracked(entity);
    }

    /**
     * 闸门。由 mixin 在 simulateFootsteps 的 HEAD 调用。
     *
     * @return true = 拦掉这一帧
     */
    public static boolean gate(LivingEntity entity) {
        if (!active() || entity == null) {
            return false;
        }
        if (useEvent) {
            // 官方事件已经接手；mixin 不再插一脚
            return false;
        }
        if (!tracked(entity)) {
            return false;
        }
        gateSeen = true;
        UUID id = entity.getUUID();
        Integer left = allowFrames.get(id);
        if (left != null && left > 0) {
            allowFrames.put(id, left - 1);
            return false;
        }
        return true;
    }

    /** 归我们管的玩家：本地玩家，或者带着档案的别人。 */
    private static boolean tracked(LivingEntity entity) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == entity) {
            return true;
        }
        return entity instanceof Player player && RemoteSteps.has(player);
    }

    /** 兜底：别让放行标记 / 旧请求堆积。 */
    public static void onClientTick() {
        Iterator<Map.Entry<UUID, Integer>> it = allowFrames.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Integer> e = it.next();
            int v = e.getValue() - 1;
            if (v <= 0) {
                it.remove();
            } else {
                e.setValue(v);
            }
        }
        long now = gameTime();
        pendingBeat.values().removeIf(t -> now - t > 5);
    }

    /**
     * 面板试听用：求 PF 立刻踩一步（用它自己的音色）。
     *
     * 旧路 PF 判据是 `entity.moveDist - dmwBase > distance`，站着不动永远攒不到，
     * 所以临时把累计位移往前推一段再放行一帧。
     * 新路直接 requestStep，不需要动 moveDist。
     *
     * @return true = 交给 PF 了；false = 没装 PF / 关掉了，调用方自己去响一声
     */
    public static boolean requestOneStep(Player p) {
        if (!active() || p == null) {
            return false;
        }
        if (!useEvent) {
            p.moveDist += 3.0f;
        }
        handoff(p.getUUID());
        return true;
    }

    /** 给状态行看的一句话：走的是哪条路 / mixin 到底打上没有。 */
    public static String gateState() {
        if (!present) {
            return "";
        }
        if (!YsmClient.CONFIG.pfCompat) {
            return " [PF关]";
        }
        if (useEvent) {
            return " [PF API]";
        }
        return gateSeen ? " [PF出声]" : " [PF闸门未触发]";
    }

    private static long gameTime() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != null) {
            return mc.level.getGameTime();
        }
        return System.currentTimeMillis() / 50L;
    }

    private static boolean classExists(String name) {
        try {
            Class.forName(name, false, PFCompat.class.getClassLoader());
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
