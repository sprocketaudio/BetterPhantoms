package net.sprocketgames.betterphantoms.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.world.entity.monster.Phantom;
import net.minecraft.world.phys.Vec3;
import net.sprocketgames.betterphantoms.EndPhantomBehaviorController;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(targets = "net.minecraft.world.entity.monster.Phantom$PhantomMoveControl")
public abstract class PhantomMoveControlMixin {
    @Shadow(aliases = "this$0")
    @Final
    private Phantom phantom;

    // PhantomMoveControl computes a flight vector without reading the movement speed attribute.
    @ModifyExpressionValue(method = "tick", at = @At(value = "NEW", target = "(DDD)Lnet/minecraft/world/phys/Vec3;"), require = 1)
    private Vec3 betterphantoms$adjustSwoop(Vec3 desiredVelocity) {
        double scale = EndPhantomBehaviorController.swoopMultiplier(phantom);
        return scale == 1.0D ? desiredVelocity : desiredVelocity.scale(scale);
    }
}
