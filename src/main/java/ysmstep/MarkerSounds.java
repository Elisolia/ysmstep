package ysmstep;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * 「标记音」：模型告诉我"现在落地了"的那声。
 *
 * 机制：模型作者在 walk / run 动画的落地帧上挂一个音频关键帧，名字填 {@code ysmstep:tick}。
 * YSM 会把它当成普通声音事件播出来；我们截住它，就知道这一帧脚落地了 ——
 * 于是不需要读模型文件、不需要玩家手动校准，也不需要破 YSM 的加密包。
 *
 * 我们故意不提供 sounds.json：注册了声音事件但没有实际音频，
 * 游戏只会记一条"找不到声音"的日志，不会真的响。真正的脚步声由我们补上。
 */
public final class MarkerSounds {

    /** 唯一的标记音 id（模型里就写这个）。 */
    public static final ResourceLocation TICK_ID = ResourceLocation.fromNamespaceAndPath(YsmStep.MODID, "tick");

    private static final DeferredRegister<SoundEvent> SOUNDS =
            DeferredRegister.create(Registries.SOUND_EVENT, YsmStep.MODID);

    public static final DeferredHolder<SoundEvent, SoundEvent> TICK = SOUNDS.register("tick",
            () -> SoundEvent.createVariableRangeEvent(TICK_ID));

    private MarkerSounds() {
    }

    public static void register(IEventBus modBus) {
        SOUNDS.register(modBus);
    }

    /** 这个声音 id 是不是我们的标记音。 */
    public static boolean isMarker(ResourceLocation id) {
        return id != null && TICK_ID.equals(id);
    }
}
