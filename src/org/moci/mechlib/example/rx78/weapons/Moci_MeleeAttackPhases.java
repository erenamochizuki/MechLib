package org.moci.mechlib.example.rx78.weapons;

/**
 * 摘自 data.scripts.weapons.melee.Moci_MeleeAttackPhases。每条光束独立记录挥砍阶段。
 * 0 表示归位、等待或收招，1 表示挥砍。左右手同时出刀时，不能共用进度。
 */
public final class Moci_MeleeAttackPhases {
    private int collisionPhase;
    private int animationPhase;
    private float collisionProgress;
    private float animationProgress;
    private float lastCollisionProgress;

    /**
     * 引擎调用 beamEffect 时，当前碰撞属于上一条射线，下一条射线的角度也已缓存。
     * 本次改角度要再过一次射线更新才影响碰撞。阶段与进度一起延迟，避免归位时误伤。
     * 返回值对应当前碰撞，getRayPhase() 则供下一次武器拦截扫描使用。
     */
    public int advance(int nextAnimationPhase, float nextProgress) {
        int currentCollisionPhase = collisionPhase;
        lastCollisionProgress = collisionProgress;
        collisionPhase = animationPhase;
        collisionProgress = animationProgress;
        animationPhase = nextAnimationPhase;
        animationProgress = nextAnimationPhase == 0 ? 0f : Math.max(0f, Math.min(1f, nextProgress));
        return currentCollisionPhase;
    }

    /** 本次回调结束后引擎即将写入的射线阶段。 */
    public int getRayPhase() {
        return collisionPhase;
    }

    /** 当前回调即将读取的碰撞阶段；只读取，不提前推进阶段。 */
    public int getCollisionPhase() {
        return collisionPhase;
    }

    /** 最近一次 advance 返回的碰撞所对应的挥砍进度。 */
    public float getLastCollisionProgress() {
        return lastCollisionProgress;
    }

    public void reset() {
        collisionPhase = 0;
        animationPhase = 0;
        collisionProgress = 0f;
        animationProgress = 0f;
        lastCollisionProgress = 0f;
    }
}
