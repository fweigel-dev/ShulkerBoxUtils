package dev.fweigel.shulkerboxutils.mixin;

import dev.fweigel.shulkerboxutils.ContainerIndexer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LevelChunk.class)
public class LevelChunkMixin {

    @Shadow
    @Final
    private Level level;

    @Inject(
        method = "setBlockState(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;I)Lnet/minecraft/world/level/block/state/BlockState;",
        at = @At("RETURN")
    )
    private void onSetBlockState(BlockPos pos, BlockState newState, int flags,
                                 CallbackInfoReturnable<BlockState> cir) {
        if (!level.isClientSide()) return;
        BlockState oldState = cir.getReturnValue();
        if (oldState == null) return;
        ContainerIndexer.onBlockChanged(level, pos, oldState, newState);
    }
}
