package dev.fweigel.shulkerboxutils.mixin;

import dev.fweigel.shulkerboxutils.ShulkerBoxUtilsClient;
import dev.fweigel.shulkerboxutils.ShulkerBoxUtilsConfig;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GuiGraphicsExtractor.class)
public class ShulkerInventoryMixin {

    @Unique
    private static final ThreadLocal<Boolean> renderingBadge = ThreadLocal.withInitial(() -> false);

    @Inject(
        method = "item(Lnet/minecraft/world/item/ItemStack;II)V",
        at = @At("TAIL")
    )
    private void renderShulkerDecorations(ItemStack stack, int x, int y, CallbackInfo ci) {
        renderBadge((GuiGraphicsExtractor) (Object) this, stack, x, y);
    }

    @Inject(
        method = "item(Lnet/minecraft/world/item/ItemStack;III)V",
        at = @At("TAIL")
    )
    private void renderShulkerDecorations(ItemStack stack, int x, int y, int seed, CallbackInfo ci) {
        renderBadge((GuiGraphicsExtractor) (Object) this, stack, x, y);
    }

    @Inject(
        method = "item(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/item/ItemStack;III)V",
        at = @At("TAIL")
    )
    private void renderShulkerDecorations(LivingEntity entity, ItemStack stack,
                                          int x, int y, int seed, CallbackInfo ci) {
        renderBadge((GuiGraphicsExtractor) (Object) this, stack, x, y);
    }

    @Unique
    private static void renderBadge(GuiGraphicsExtractor self, ItemStack stack, int x, int y) {
        if (renderingBadge.get()) return;
        if (stack.isEmpty()) return;
        if (ShulkerBoxUtilsClient.isSearchScreenOpen()) return;
        if (!(stack.getItem() instanceof BlockItem bi)) return;
        if (!(bi.getBlock() instanceof ShulkerBoxBlock)) return;

        boolean badgeEnabled = ShulkerBoxUtilsConfig.isBadgeEnabled();
        boolean fillEnabled = ShulkerBoxUtilsConfig.isFillIndicatorEnabled();
        if (!badgeEnabled && !fillEnabled) return;

        ItemContainerContents contents = stack.get(DataComponents.CONTAINER);
        int filledSlots = 0;
        ItemStack firstItem = ItemStack.EMPTY;
        boolean uniform = true;
        Item singleType = null;

        if (contents != null) {
            NonNullList<ItemStack> items = NonNullList.withSize(27, ItemStack.EMPTY);
            contents.copyInto(items);
            for (ItemStack item : items) {
                if (!item.isEmpty()) {
                    filledSlots++;
                    if (firstItem.isEmpty()) firstItem = item;
                    if (singleType == null) singleType = item.getItem();
                    else if (singleType != item.getItem()) uniform = false;
                }
            }
        }

        if (badgeEnabled && !firstItem.isEmpty()) {
            if (!ShulkerBoxUtilsConfig.isUniformOnly() || uniform) {
                var pose = self.pose();
                pose.pushMatrix();
                pose.translate(x + 4, y + 4);
                pose.scale(0.5f, 0.5f);
                renderingBadge.set(true);
                try {
                    self.item(firstItem, 0, 0);
                } finally {
                    renderingBadge.set(false);
                    pose.popMatrix();
                }
            }
        }

        if (fillEnabled) {
            float fillFraction = filledSlots / 27.0f;
            float displayFraction = 1.0f - fillFraction;
            int barWidth = Math.max(1, Math.round(13.0f * displayFraction));
            int rgb = Mth.hsvToRgb(displayFraction / 3.0f, 1.0f, 1.0f);
            self.fill(x + 2, y + 13, x + 15, y + 15, 0xFF000000);
            self.fill(x + 2, y + 13, x + 2 + barWidth, y + 14, 0xFF000000 | rgb);
        }
    }
}
