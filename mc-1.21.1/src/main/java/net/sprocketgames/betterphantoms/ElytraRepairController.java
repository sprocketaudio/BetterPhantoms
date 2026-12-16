package net.sprocketgames.betterphantoms;

import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

public final class ElytraRepairController {
    private ElytraRepairController() {
    }

    public static int repairPerMaterial(ItemStack equipment, ItemStack material, int vanillaAmount) {
        if (!equipment.is(Items.ELYTRA) || !material.is(Items.PHANTOM_MEMBRANE) || vanillaAmount <= 0) {
            return vanillaAmount;
        }
        double efficiency = Mth.clamp(Config.elytraRepairEffectiveness, 0.1D, 1.0D);
        return Math.max(1, (int) Math.round(vanillaAmount * efficiency));
    }
}
