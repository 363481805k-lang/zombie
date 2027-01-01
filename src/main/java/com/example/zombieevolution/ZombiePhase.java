package com.example.zombieevolution;

import net.minecraft.world.entity.LivingEntity;

// How hurt the Titan is, and what that does to him. Shared by the server and the renderer
class ZombiePhase {
    static float health(LivingEntity titan) {
        return titan.getHealth() / titan.getMaxHealth();
    }

    // One step for every 5% lost: 0 (fresh) to 19
    static int burn(LivingEntity titan) {
        return Math.max(0, Math.min(19, (int) ((1 - health(titan)) * 20 + 0.001F)));
    }

    static boolean burnt(LivingEntity titan) { // the broken, charred form
        return health(titan) <= 0.35F;
    }

    // The colour multiplier for his body and vines: darker with every 5% lost
    static int tint(LivingEntity titan) {
        int burn = burn(titan);
        boolean burnt = burnt(titan);
        float shade = burnt ? 1 - (burn - 13) * 0.035F : 1 - burn * 0.032F;
        return 0xFF000000 | (int) (shade * 255) << 16 | (int) (shade * (burnt ? 0.92F : 0.9F) * 255) << 8
                | (int) (shade * (burnt ? 0.9F : 0.84F) * 255);
    }

    static boolean exhausted(LivingEntity titan) { // last 10%
        return health(titan) <= 0.10F;
    }

    static boolean frenzied(LivingEntity titan) { // 25% down to 10%
        return health(titan) <= 0.25F && !exhausted(titan);
    }

    // One step for every 10% lost, up to 7
    static int anger(LivingEntity titan) {
        return Math.max(0, Math.min(7, (int) ((1 - health(titan)) * 10 + 0.001F)));
    }

    static float damage(LivingEntity titan) {
        if (exhausted(titan)) return 0.3F;
        if (frenzied(titan)) return 2.0F;
        return 1 + 0.08F * anger(titan) + (burnt(titan) ? 0.15F : 0);
    }

    // Multiplies the time between attacks: smaller is more often
    static float delay(LivingEntity titan) {
        if (exhausted(titan)) return 3.0F;
        if (frenzied(titan)) return 0.4F;
        return (1 - 0.055F * anger(titan)) * (burnt(titan) ? 0.9F : 1);
    }

    static double speed(LivingEntity titan) {
        if (exhausted(titan)) return 0.16;
        if (frenzied(titan)) return 0.43;
        return 0.32 + 0.008 * anger(titan);
    }

    // Warning time before an attack lands. Shorter when angry, but always long enough to react
    static int windup(LivingEntity titan, int normal) {
        return Math.max(10, Math.round(normal * Math.min(1.3F, 0.5F + 0.5F * delay(titan))));
    }
}
