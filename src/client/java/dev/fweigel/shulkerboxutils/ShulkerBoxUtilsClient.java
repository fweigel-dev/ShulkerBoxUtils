package dev.fweigel.shulkerboxutils;

import com.mojang.blaze3d.platform.InputConstants;
import dev.fweigel.mobutils.core.client.util.ItemStackUtils;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.ClientTooltipComponentCallback;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.ShulkerBoxScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;

import java.util.List;

public class ShulkerBoxUtilsClient implements ClientModInitializer {

    private static final int TICKS_PER_INVENTORY_SCAN = 20;
    private static final int TICKS_PER_REVALIDATION = 100;
    private static final int SHULKER_SLOTS = 27;

    private static KeyMapping configKey;
    private static KeyMapping searchKey;
    private static int tickCounter = 0;
    private static volatile Screen currentScreen;

    public static boolean isSearchScreenOpen() {
        return currentScreen instanceof ContainerSearchScreen;
    }

    @Override
    public void onInitializeClient() {
        KeyMapping.Category category = KeyMapping.Category.register(
                Identifier.fromNamespaceAndPath("shulkerboxutils", "general"));
        configKey = KeyMappingHelper.registerKeyMapping(
                new KeyMapping("key.shulkerboxutils.config", InputConstants.KEY_B, category));
        searchKey = KeyMappingHelper.registerKeyMapping(
                new KeyMapping("key.shulkerboxutils.search", InputConstants.KEY_N, category));

        ClientTooltipComponentCallback.EVENT.register(data ->
                data instanceof ShulkerBoxTooltipData tooltipData ? new ShulkerBoxTooltipComponent(tooltipData) : null);

        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) ->
                ShulkerBoxUtilsStorage.loadForWorld(client));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            ShulkerBoxUtilsStorage.save();
            ShulkerBoxUtilsStorage.flush();
        });

        ClientTickEvents.END_CLIENT_TICK.register(this::onEndTick);
        ClientChunkEvents.CHUNK_LOAD.register(ContainerIndexer::pruneChunk);
        LevelRenderEvents.COLLECT_SUBMITS.register(ContainerHighlightRenderer::render);

        UseBlockCallback.EVENT.register((player, level, hand, hitResult) -> {
            if (level.isClientSide()) {
                ContainerIndexer.onUseBlock(player, level, hand, hitResult);
                if (level.getBlockEntity(hitResult.getBlockPos()) instanceof ShulkerBoxBlockEntity) {
                    ShulkerBoxUtilsCache.openedShulkerPos = hitResult.getBlockPos().immutable();
                }
            }
            return InteractionResult.PASS;
        });

        ScreenEvents.AFTER_INIT.register((minecraft, screen, width, height) -> {
            currentScreen = screen;
            ScreenEvents.remove(screen).register(removed -> {
                if (currentScreen == removed) currentScreen = null;
            });
            if (screen instanceof AbstractContainerScreen<?> containerScreen) {
                ScreenEvents.remove(screen).register(removed -> ContainerIndexer.onScreenClosed(containerScreen));
            }
            if (screen instanceof ShulkerBoxScreen shulkerScreen) {
                trackShulkerScreen(shulkerScreen);
            }
        });
    }

    private void onEndTick(Minecraft client) {
        while (configKey.consumeClick()) {
            client.setScreenAndShow(new ShulkerBoxUtilsScreen());
        }
        while (searchKey.consumeClick()) {
            client.setScreenAndShow(new ContainerSearchScreen());
        }
        tickCounter++;
        if (tickCounter % TICKS_PER_INVENTORY_SCAN == 0) {
            ContainerIndexer.scanPlayerInventory(client);
        }
        ContainerIndexer.indexConfirmedPlacements(client);
        if (tickCounter % TICKS_PER_REVALIDATION == 0) {
            ContainerIndexer.revalidateLoaded(client);
        }
        ShulkerBoxUtilsStorage.tick();
    }

    private static void trackShulkerScreen(ShulkerBoxScreen screen) {
        ItemStack[] lastFirst = { firstItem(screen) };
        boolean[] lastUniform = { isUniform(screen) };
        if (!lastFirst[0].isEmpty()) {
            updateCache(lastFirst[0], lastUniform[0]);
        }

        ScreenEvents.afterTick(screen).register(s -> {
            ItemStack currentFirst = firstItem(screen);
            boolean currentUniform = isUniform(screen);
            if (!ItemStack.isSameItem(currentFirst, lastFirst[0]) || currentUniform != lastUniform[0]) {
                lastFirst[0] = currentFirst.copy();
                lastUniform[0] = currentUniform;
                updateCache(lastFirst[0], lastUniform[0]);
            }
        });

        ScreenEvents.remove(screen).register(s -> {
            BlockPos pos = ShulkerBoxUtilsCache.openedShulkerPos;
            if (pos == null) return;
            if (lastFirst[0].isEmpty()) {
                ShulkerBoxUtilsCache.forgetContents(pos);
            } else {
                ShulkerBoxUtilsCache.put(pos, currentDimension(), lastFirst[0].copy(), lastUniform[0]);
            }
            ShulkerBoxUtilsCache.openedShulkerPos = null;
            ShulkerBoxUtilsStorage.save();
        });
    }

    private static List<ItemStack> shulkerSlotItems(ShulkerBoxScreen screen) {
        return screen.getMenu().slots.stream()
                .filter(slot -> slot.index < SHULKER_SLOTS)
                .map(Slot::getItem)
                .toList();
    }

    private static ItemStack firstItem(ShulkerBoxScreen screen) {
        return shulkerSlotItems(screen).stream()
                .filter(stack -> !stack.isEmpty())
                .findFirst()
                .orElse(ItemStack.EMPTY);
    }

    private static boolean isUniform(ShulkerBoxScreen screen) {
        List<ItemStack> items = shulkerSlotItems(screen);
        return items.stream().allMatch(ItemStack::isEmpty) || !ItemStackUtils.getUniformItem(items).isEmpty();
    }

    private static void updateCache(ItemStack firstItem, boolean uniform) {
        BlockPos pos = ShulkerBoxUtilsCache.openedShulkerPos;
        if (pos == null) return;
        ShulkerBoxUtilsCache.SCREEN_AUTHORITATIVE.add(pos);
        if (firstItem.isEmpty()) {
            ShulkerBoxUtilsCache.forgetContents(pos);
        } else {
            ShulkerBoxUtilsCache.put(pos, currentDimension(), firstItem.copy(), uniform);
        }
    }

    private static String currentDimension() {
        var level = Minecraft.getInstance().level;
        return level == null ? null : ContainerIndexer.dimensionId(level);
    }
}
