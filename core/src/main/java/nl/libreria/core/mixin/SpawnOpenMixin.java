package nl.libreria.core.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import nl.libreria.core.Services;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/**
 * The world spawn's protection lets only operators click blocks there. A block opened to visitors (a waystone whose
 * placer switched it open) may be clicked by anyone all the same; only that click, nothing built against it.
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class SpawnOpenMixin {
	@Shadow
	public ServerPlayer player;

	@WrapOperation(method = "handleUseItemOn", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/server/level/ServerLevel;mayInteract(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/core/BlockPos;)Z"))
	private boolean libreria$openAtSpawn(ServerLevel level, Entity entity, BlockPos pos, Operation<Boolean> original) {
		if (original.call(level, entity, pos)) return true;
		// Inside the world border only: outside it nothing may be clicked
		return level.getWorldBorder().isWithinBounds(pos) && Services.mayClickOpen(this.player, level, pos);
	}
}
