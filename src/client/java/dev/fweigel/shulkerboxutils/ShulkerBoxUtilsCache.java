package dev.fweigel.shulkerboxutils;

import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public final class ShulkerBoxUtilsCache {

    public static final Map<BlockPos, ItemStack> ITEMS = new ConcurrentHashMap<>();
    public static final Map<BlockPos, Boolean> IS_UNIFORM = new ConcurrentHashMap<>();
    public static final Set<BlockPos> SCREEN_AUTHORITATIVE = ConcurrentHashMap.newKeySet();
    public static final Map<BlockPos, String> DIMENSIONS = new ConcurrentHashMap<>();

    public static volatile BlockPos openedShulkerPos = null;

    private ShulkerBoxUtilsCache() {}

    public static boolean inDimension(BlockPos pos, String dim) {
        String knownDim = DIMENSIONS.get(pos);
        return knownDim == null || knownDim.equals(dim);
    }

    public static void put(BlockPos pos, String dim, ItemStack item, boolean uniform) {
        ITEMS.put(pos, item);
        IS_UNIFORM.put(pos, uniform);
        if (dim != null) DIMENSIONS.put(pos, dim);
    }

    public static void forgetContents(BlockPos pos) {
        ITEMS.remove(pos);
        IS_UNIFORM.remove(pos);
        DIMENSIONS.remove(pos);
    }

    public static void remove(BlockPos pos) {
        forgetContents(pos);
        SCREEN_AUTHORITATIVE.remove(pos);
    }

    public static void clear() {
        ITEMS.clear();
        IS_UNIFORM.clear();
        SCREEN_AUTHORITATIVE.clear();
        DIMENSIONS.clear();
        openedShulkerPos = null;
    }
}
