// 编译期占位（不会被放进 jar）。
//
// 来自 Presence Footsteps (NeoForge) 的公开 API（MIT，ZCRAFT-NPE/Presence-Footsteps-NeoForge
// commit a7ca803 "feat(api): support externally driven footstep timing"）。
// 运行时真正的类由 Presence Footsteps 提供；这里只是让 ysmstep 能编译，
// tasks.named('jar') 会把 eu/ha3/presencefootsteps/api/** 排除掉。
package eu.ha3.presencefootsteps.api;

import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.ICancellableEvent;

public final class FootstepTimingEvent extends Event implements ICancellableEvent {
    private final LivingEntity entity;
    private boolean stepRequested;

    public FootstepTimingEvent(LivingEntity entity) {
        this.entity = entity;
    }

    public LivingEntity getEntity() {
        return entity;
    }

    public void requestStep() {
        stepRequested = true;
    }

    public boolean isStepRequested() {
        return stepRequested;
    }
}
