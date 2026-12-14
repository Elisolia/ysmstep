package ysmstep;

import eu.ha3.presencefootsteps.api.FootstepTimingEvent;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.neoforge.common.NeoForge;

/**
 * Presence Footsteps (NeoForge) 的官方节拍接口（2026-11 起）。
 *
 * PF 现在会在 simulateFootsteps 开头发一个 FootstepTimingEvent：
 *   · setCanceled(true)  → 这一 tick 的自动脚步不响
 *   · requestStep()      → 就算没走到距离阈值，也立刻踩一步
 *
 * 我们只在「归我们管」的实体上接手：本地玩家，以及带着档案的其他玩家。
 * 其余实体（生物、路人玩家）不动它，PF 保持原来的自动节奏。
 *
 * 这个类只在运行时确认 FootstepTimingEvent 类存在之后才会被加载（见 YsmClient.init），
 * 所以旧版 PF 下不会因为缺类报错 —— 那时继续用 PFTerrestrialGateMixin 的老闸门。
 */
public final class PFTimingHook {

    private PFTimingHook() {
    }

    /** 注册监听。返回是否成功（失败就退回 mixin 闸门）。 */
    public static boolean install() {
        try {
            NeoForge.EVENT_BUS.addListener(PFTimingHook::onTiming);
            YsmStep.LOG.info("[ysmstep] 已接上 Presence Footsteps 官方节拍接口（FootstepTimingEvent）");
            return true;
        } catch (Throwable t) {
            YsmStep.LOG.warn("[ysmstep] 注册 PF 节拍事件失败，退回 mixin 闸门：{}", t.toString());
            return false;
        }
    }

    private static void onTiming(FootstepTimingEvent event) {
        LivingEntity entity = event.getEntity();
        if (!PFCompat.managed(entity)) {
            return;
        }
        if (PFCompat.consumeBeat(entity.getUUID())) {
            event.requestStep();
        } else {
            event.setCanceled(true);
        }
    }
}
