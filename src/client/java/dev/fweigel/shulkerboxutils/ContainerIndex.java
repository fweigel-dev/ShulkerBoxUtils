package dev.fweigel.shulkerboxutils;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public final class ContainerIndex {

    public static final String PLAYER_KEY = "player|carried";

    public enum ContainerType {
        CHEST, BARREL, SHULKER, OTHER, PLAYER
    }

    public static final class IndexedContainer {
        public final String key;
        public final String dimension;
        public final BlockPos pos;
        public final ContainerType type;
        public volatile String blockId;
        public final Map<String, Integer> counts = new ConcurrentHashMap<>();
        public final Map<String, ItemStack> icons = new ConcurrentHashMap<>();
        public final Map<String, List<ChainCount>> chainsByItem = new ConcurrentHashMap<>();

        IndexedContainer(String key, String dimension, BlockPos pos, ContainerType type, String blockId) {
            this.key = key;
            this.dimension = dimension;
            this.pos = pos.immutable();
            this.type = type;
            this.blockId = blockId == null ? "" : blockId;
        }
    }

    public record Contents(Map<String, Integer> counts, Map<String, ItemStack> icons,
                           Map<String, List<ChainCount>> chainsByItem) {
        public Contents() {
            this(new HashMap<>(), new HashMap<>(), new HashMap<>());
        }
    }

    public record SearchHit(String itemId, ItemStack icon, int totalCount, List<LocationHit> locations) {}

    public record LocationHit(IndexedContainer container, int count, List<String> chain) {}

    public static class ChainCount {
        public List<String> chain = List.of();
        public int count;

        public ChainCount() {}

        public ChainCount(List<String> chain, int count) {
            this.chain = chain == null ? List.of() : List.copyOf(chain);
            this.count = count;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof ChainCount other)) return false;
            return count == other.count && chain.equals(other.chain);
        }

        @Override
        public int hashCode() {
            return 31 * chain.hashCode() + count;
        }
    }

    public static final Map<String, IndexedContainer> CONTAINERS = new ConcurrentHashMap<>();
    public static final Map<String, Set<String>> MARKED_ITEMS_BY_CONTAINER = new ConcurrentHashMap<>();

    public static volatile BlockPos openedContainerPos = null;
    public static volatile String openedContainerDimension = null;

    private ContainerIndex() {}

    public static String keyFor(String dimension, BlockPos pos) {
        return dimension + "|" + pos.getX() + "," + pos.getY() + "," + pos.getZ();
    }

    public static void store(String dimension, BlockPos pos, ContainerType type, String blockId, Contents contents) {
        storeKey(keyFor(dimension, pos), dimension, pos, type, blockId, contents);
    }

    public static void storeKey(String key, String dimension, BlockPos pos, ContainerType type,
                                String blockId, Contents contents) {
        if (contents.counts() == null || contents.counts().isEmpty()) {
            removeKey(key);
            return;
        }
        IndexedContainer entry = new IndexedContainer(key, dimension, pos, type, blockId);
        entry.counts.putAll(contents.counts());
        contents.icons().forEach((itemId, icon) -> {
            if (icon != null && !icon.isEmpty()) entry.icons.put(itemId, icon.copy());
        });
        if (contents.chainsByItem() != null) {
            contents.chainsByItem().forEach((itemId, chains) -> {
                if (chains == null) return;
                List<ChainCount> copy = new ArrayList<>();
                for (ChainCount cc : chains) {
                    if (cc != null && cc.count > 0) copy.add(new ChainCount(cc.chain, cc.count));
                }
                if (!copy.isEmpty()) entry.chainsByItem.put(itemId, List.copyOf(copy));
            });
        }
        CONTAINERS.put(key, entry);
        Set<String> marks = MARKED_ITEMS_BY_CONTAINER.get(key);
        if (marks != null) {
            marks.retainAll(contents.counts().keySet());
            if (marks.isEmpty()) MARKED_ITEMS_BY_CONTAINER.remove(key);
        }
    }

    public static boolean removeAt(String dimension, BlockPos pos) {
        return removeKey(keyFor(dimension, pos));
    }

    private static boolean removeKey(String key) {
        MARKED_ITEMS_BY_CONTAINER.remove(key);
        return CONTAINERS.remove(key) != null;
    }

    public static void clear() {
        CONTAINERS.clear();
        MARKED_ITEMS_BY_CONTAINER.clear();
        openedContainerPos = null;
        openedContainerDimension = null;
    }

    public static int placedContainerCount() {
        return (int) CONTAINERS.values().stream().filter(c -> c.type != ContainerType.PLAYER).count();
    }

    public static List<SearchHit> search(String query) {
        String q = query == null ? "" : query.trim().toLowerCase();
        Map<String, List<LocationHit>> locationsByItem = new HashMap<>();
        for (IndexedContainer container : CONTAINERS.values()) {
            container.counts.forEach((itemId, count) -> {
                if (!matches(itemId, container.icons.get(itemId), q)) return;
                List<LocationHit> locations = locationsByItem.computeIfAbsent(itemId, k -> new ArrayList<>());
                List<ChainCount> chains = container.chainsByItem.get(itemId);
                if (chains == null || chains.isEmpty()) {
                    locations.add(new LocationHit(container, count, List.of()));
                    return;
                }
                for (ChainCount cc : chains) {
                    if (cc.count > 0) locations.add(new LocationHit(container, cc.count, cc.chain));
                }
            });
        }
        List<SearchHit> hits = new ArrayList<>();
        locationsByItem.forEach((itemId, locations) -> {
            locations.sort(Comparator.comparingInt(LocationHit::count).reversed());
            int total = locations.stream().mapToInt(LocationHit::count).sum();
            hits.add(new SearchHit(itemId, firstIcon(itemId, locations), total, locations));
        });
        hits.sort(Comparator.comparingInt(SearchHit::totalCount).reversed());
        return hits;
    }

    private static boolean matches(String itemId, ItemStack icon, String q) {
        if (q.isEmpty()) return true;
        String path = idPath(itemId);
        if (path.replace('_', ' ').contains(q) || path.contains(q.replace(' ', '_'))) return true;
        return icon != null && !icon.isEmpty() && icon.getHoverName().getString().toLowerCase().contains(q);
    }

    private static ItemStack firstIcon(String itemId, List<LocationHit> locations) {
        for (LocationHit loc : locations) {
            ItemStack icon = loc.container().icons.get(itemId);
            if (icon != null && !icon.isEmpty()) return icon;
        }
        return parseItem(itemId);
    }

    public static String displayName(String itemId, ItemStack icon) {
        if (icon != null && !icon.isEmpty()) return icon.getHoverName().getString();
        return idPath(itemId).replace('_', ' ');
    }

    private static String idPath(String itemId) {
        return itemId.substring(itemId.indexOf(':') + 1);
    }

    public static String itemToId(ItemStack stack) {
        return itemToId(stack.getItem());
    }

    public static String itemToId(Item item) {
        return BuiltInRegistries.ITEM.getKey(item).toString();
    }

    public static ItemStack parseItem(String id) {
        if (id == null || id.isEmpty()) return ItemStack.EMPTY;
        Identifier identifier = Identifier.tryParse(id);
        if (identifier == null) return ItemStack.EMPTY;
        Item item = BuiltInRegistries.ITEM.getValue(identifier);
        return item == null || item == Items.AIR ? ItemStack.EMPTY : new ItemStack(item);
    }
}
