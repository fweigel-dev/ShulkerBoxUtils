package dev.fweigel.shulkerboxutils;

import dev.fweigel.mobutils.core.client.storage.WorldScopedStorage;
import dev.fweigel.shulkerboxutils.ContainerIndex.ChainCount;
import dev.fweigel.shulkerboxutils.ContainerIndex.Contents;
import dev.fweigel.shulkerboxutils.ContainerIndex.ContainerType;
import dev.fweigel.shulkerboxutils.ContainerIndex.IndexedContainer;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

public final class ShulkerBoxUtilsStorage {

    private static final Logger LOGGER = LoggerFactory.getLogger(ShulkerBoxUtilsStorage.class);
    private static final WorldScopedStorage<SaveData> STORAGE =
            new WorldScopedStorage<>("shulkerboxutils", SaveData.class, LOGGER);
    private static final long MIN_SAVE_INTERVAL_MS = 3000;
    private static final ExecutorService WRITER = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "ShulkerBoxUtils-Save");
        thread.setDaemon(true);
        return thread;
    });

    private static volatile boolean dirty = false;
    private static long lastWrite = 0;
    private static Future<?> lastWriteTask = null;

    private static class SaveData {
        Map<String, String> items;
        Map<String, String> itemDimensions;
        List<String> nonUniformPositions;
        Boolean badgeEnabled;
        Boolean worldIconEnabled;
        Boolean uniformOnly;
        Boolean fillIndicatorEnabled;
        Boolean contentsPreviewEnabled;
        Map<String, IndexedContainerData> containers;
    }

    private static class IndexedContainerData {
        String dimension;
        int x;
        int y;
        int z;
        String type;
        String block;
        String color;
        Map<String, Integer> items;
        Map<String, List<ChainCount>> chains;
    }

    private ShulkerBoxUtilsStorage() {}

    public static void loadForWorld(Minecraft client) {
        awaitPendingWrite();
        dirty = false;
        ShulkerBoxUtilsCache.clear();
        ContainerIndex.clear();
        STORAGE.loadForWorld(client).ifPresentOrElse(data -> {
            loadShulkerBadges(data);
            loadContainers(data);
            ShulkerBoxUtilsConfig.setBadgeEnabled(data.badgeEnabled == null || data.badgeEnabled);
            ShulkerBoxUtilsConfig.setWorldIconEnabled(data.worldIconEnabled == null || data.worldIconEnabled);
            ShulkerBoxUtilsConfig.setUniformOnly(Boolean.TRUE.equals(data.uniformOnly));
            ShulkerBoxUtilsConfig.setFillIndicatorEnabled(data.fillIndicatorEnabled == null || data.fillIndicatorEnabled);
            ShulkerBoxUtilsConfig.setContentsPreviewEnabled(data.contentsPreviewEnabled == null || data.contentsPreviewEnabled);
        }, ShulkerBoxUtilsConfig::reset);
        adoptDimensionsFromIndexedShulkers();
    }

    private static void loadShulkerBadges(SaveData data) {
        if (data.items == null) return;
        data.items.forEach((posKey, itemId) -> {
            BlockPos pos = parsePos(posKey);
            ItemStack stack = ContainerIndex.parseItem(itemId);
            if (pos == null || stack.isEmpty()) return;
            String dim = data.itemDimensions == null ? null : data.itemDimensions.get(posKey);
            boolean uniform = data.nonUniformPositions == null || !data.nonUniformPositions.contains(posKey);
            ShulkerBoxUtilsCache.put(pos, dim == null || dim.isEmpty() ? null : dim, stack, uniform);
            ShulkerBoxUtilsCache.SCREEN_AUTHORITATIVE.add(pos);
        });
    }

    private static void loadContainers(SaveData data) {
        if (data.containers == null) return;
        for (IndexedContainerData entry : data.containers.values()) {
            if (entry.dimension == null || entry.items == null) continue;
            BlockPos pos = new BlockPos(entry.x, entry.y, entry.z);
            ContainerType type = parseType(entry.type);
            Contents contents = new Contents();
            contents.counts().putAll(entry.items);
            entry.items.keySet().forEach(itemId -> contents.icons().put(itemId, ContainerIndex.parseItem(itemId)));
            if (entry.chains != null) contents.chainsByItem().putAll(entry.chains);
            String key = type == ContainerType.PLAYER ? ContainerIndex.PLAYER_KEY : ContainerIndex.keyFor(entry.dimension, pos);
            ContainerIndex.storeKey(key, entry.dimension, pos, type, blockIdOf(entry, type), contents);
        }
    }

    private static ContainerType parseType(String type) {
        try {
            return ContainerType.valueOf(type);
        } catch (IllegalArgumentException | NullPointerException e) {
            return ContainerType.OTHER;
        }
    }

    private static String blockIdOf(IndexedContainerData entry, ContainerType type) {
        if (entry.block != null && !entry.block.isEmpty()) return entry.block;
        if (type == ContainerType.SHULKER && entry.color != null && !entry.color.isEmpty()) {
            return "minecraft:" + entry.color + "_shulker_box";
        }
        return "";
    }

    private static void adoptDimensionsFromIndexedShulkers() {
        for (BlockPos pos : ShulkerBoxUtilsCache.ITEMS.keySet()) {
            if (ShulkerBoxUtilsCache.DIMENSIONS.containsKey(pos)) continue;
            List<String> dimensions = ContainerIndex.CONTAINERS.values().stream()
                    .filter(c -> c.type == ContainerType.SHULKER && c.pos.equals(pos))
                    .map(c -> c.dimension)
                    .toList();
            if (dimensions.size() == 1) ShulkerBoxUtilsCache.DIMENSIONS.put(pos, dimensions.getFirst());
        }
    }

    public static void save() {
        dirty = true;
    }

    public static void tick() {
        if (dirty && System.currentTimeMillis() - lastWrite >= MIN_SAVE_INTERVAL_MS) {
            writeNow();
        }
    }

    public static void flush() {
        if (dirty) writeNow();
        awaitPendingWrite();
    }

    private static void writeNow() {
        dirty = false;
        lastWrite = System.currentTimeMillis();
        SaveData data = snapshot();
        lastWriteTask = WRITER.submit(() -> STORAGE.save(data));
    }

    private static void awaitPendingWrite() {
        Future<?> task = lastWriteTask;
        if (task == null) return;
        try {
            task.get(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            LOGGER.warn("Waiting for shulkerboxutils save failed", e);
        }
        lastWriteTask = null;
    }

    private static SaveData snapshot() {
        SaveData data = new SaveData();
        data.items = new HashMap<>();
        data.itemDimensions = new HashMap<>();
        data.nonUniformPositions = new ArrayList<>();
        ShulkerBoxUtilsCache.ITEMS.forEach((pos, stack) -> {
            String posKey = posToString(pos);
            data.items.put(posKey, ContainerIndex.itemToId(stack));
            String dim = ShulkerBoxUtilsCache.DIMENSIONS.get(pos);
            if (dim != null) data.itemDimensions.put(posKey, dim);
            if (Boolean.FALSE.equals(ShulkerBoxUtilsCache.IS_UNIFORM.get(pos))) {
                data.nonUniformPositions.add(posKey);
            }
        });
        data.badgeEnabled = ShulkerBoxUtilsConfig.isBadgeEnabled();
        data.worldIconEnabled = ShulkerBoxUtilsConfig.isWorldIconEnabled();
        data.uniformOnly = ShulkerBoxUtilsConfig.isUniformOnly();
        data.fillIndicatorEnabled = ShulkerBoxUtilsConfig.isFillIndicatorEnabled();
        data.contentsPreviewEnabled = ShulkerBoxUtilsConfig.isContentsPreviewEnabled();
        data.containers = new HashMap<>();
        for (IndexedContainer container : ContainerIndex.CONTAINERS.values()) {
            IndexedContainerData entry = new IndexedContainerData();
            entry.dimension = container.dimension;
            entry.x = container.pos.getX();
            entry.y = container.pos.getY();
            entry.z = container.pos.getZ();
            entry.type = container.type.name();
            entry.block = container.blockId;
            entry.items = new HashMap<>(container.counts);
            entry.chains = new HashMap<>(container.chainsByItem);
            data.containers.put(container.key, entry);
        }
        return data;
    }

    private static String posToString(BlockPos pos) {
        return pos.getX() + "," + pos.getY() + "," + pos.getZ();
    }

    private static BlockPos parsePos(String posKey) {
        String[] parts = posKey.split(",");
        if (parts.length != 3) return null;
        try {
            return new BlockPos(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
