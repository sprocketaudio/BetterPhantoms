package net.sprocketgames.betterphantoms.mixin;

import net.minecraft.world.inventory.AnvilMenu;
import net.sprocketgames.betterphantoms.ElytraRepairController;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(AnvilMenu.class)
public abstract class AnvilMenuMixin {
    // Both the first repair and each loop iteration clamp the material's value to remaining damage.
    // Leave the original menu in charge of cost, naming, material consumption and the survival limit.
    @ModifyArg(method = "createResultInternal", at = @At(value = "INVOKE", target = "Ljava/lang/Math;min(II)I"),
            index = 1, require = 2, allow = 2)
    private int betterphantoms$repairAmount(int vanillaAmount) {
        AnvilMenu menu = (AnvilMenu) (Object) this;
        return ElytraRepairController.repairPerMaterial(menu.getSlot(0).getItem(), menu.getSlot(1).getItem(), vanillaAmount);
    }
}
