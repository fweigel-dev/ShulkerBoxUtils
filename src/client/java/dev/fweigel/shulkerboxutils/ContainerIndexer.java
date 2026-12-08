package dev.fweigel.shulkerboxutils;

import dev.fweigel.shulkerboxutils.ContainerIndex.ChainCount;
import dev.fweigel.shulkerboxutils.ContainerIndex.Contents;
import dev.fweigel.shulkerboxutils.ContainerIndex.ContainerType;
import dev.fweigel.shulkerboxutils.ContainerIndex.IndexedContainer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ShulkerBoxMenu;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.BlockHitResult;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class ContainerIndexer {

    private static final int MAX_NESTING_DEPTH = 8;
    private static final int PLAYER_INVENTORY_SLOTS = 36;
    private static final int MAX_CONTAINER_SLOTS = 54;
    private static final long PLACEMENT_TIMEOUT_MS = 1500;
    private static final int MAX_PENDING_PLACEMENTS = 8;

    private record PendingPlacement(String dimension, BlockPos pos, Block block,
                                    List<ItemStack> contents, long expiresAt) {}

    private static final List<PendingPlacement> PENDING_PLACEMENTS = new ArrayList<>();

    private ContainerIndexer() {}

    public static void onUseBlock(Player player, Level level, InteractionHand hand, BlockHitResult hitResult) {
        BlockPos pos = hitResult.getBlockPos();
        if (level.getBlockEntity(pos) instanceof Container || vanillaContainerType(level.getBlockState(pos).getBlock()) != null) {
            ContainerIndex.openedContainerPos = pos.immutable();
            ContainerIndex.openedContainerDimension = dimensionId(level);
        }
        rememberContainerItemPlacement(player, level, hand, hitResult);
    }

    private static void rememberContainerItemPlacement(Player player, Level level, InteractionHand hand,
                                                       BlockHitResult hitResult) {
        ItemStack handStack = player.getItemInHand(hand);
        if (!(handStack.getItem() instanceof BlockItem blockItem)) return;
        if (vanillaContainerType(blockItem.getBlock()) == null) return;
        ItemContainerContents contents = handStack.get(DataComponents.CONTAINER);
        if (contents == null) return;
        List<ItemStack> items = contents.nonEmptyItemCopyStream().toList();
        if (items.isEmpty()) return;
        BlockPos placePos = hitResult.getBlockPos().relative(hitResult.getDirection()).immutable();
        PENDING_PLACEMENTS.add(new PendingPlacement(dimensionId(level), placePos, blockItem.getBlock(),
                items, System.currentTimeMillis() + PLACEMENT_TIMEOUT_MS));
        while (PENDING_PLACEMENTS.size() > MAX_PENDING_PLACEMENTS) PENDING_PLACEMENTS.removeFirst();
    }

    public static void indexConfirmedPlacements(Minecraft client) {
        if (PENDING_PLACEMENTS.isEmpty() || client.level == null) return;
        ClientLevel level = client.level;
        String dim = dimensionId(level);
        long now = System.currentTimeMillis();
        PENDING_PLACEMENTS.removeIf(placement -> {
            if (now > placement.expiresAt() || !placement.dimension().equals(dim)) return true;
            if (level.getBlockState(placement.pos()).getBlock() != placement.block()) return false;
            Contents contents = new Contents();
            for (ItemStack stack : placement.contents()) {
                collectNested(stack, contents, List.of(), 0);
            }
            BlockPos pos = placement.pos();
            ContainerIndex.store(dim, pos, containerTypeOrOther(level, pos), containerItemIdAt(level, pos), contents);
            ShulkerBoxUtilsStorage.save();
            return true;
        });
    }

    public static void onScreenClosed(AbstractContainerScreen<?> screen) {
        BlockPos pos = ContainerIndex.openedContainerPos;
        String dim = ContainerIndex.openedContainerDimension;
        ContainerIndex.openedContainerPos = null;
        ContainerIndex.openedContainerDimension = null;
        if (pos == null || dim == null) return;

        ClientLevel level = Minecraft.getInstance().level;
        if (level == null || !dimensionId(level).equals(dim)) return;

        if (containerTypeAt(level, pos) == null) {
            ContainerIndex.removeAt(dim, pos);
            ShulkerBoxUtilsStorage.save();
            return;
        }

        AbstractContainerMenu menu = screen.getMenu();
        int containerSlots = Math.min(containerSlotCount(menu), menu.slots.size());
        if (containerSlots <= 0) return;

        Contents contents = new Contents();
        for (int i = 0; i < containerSlots; i++) {
            collectNested(menu.slots.get(i).getItem(), contents, List.of(), 0);
        }

        BlockPos storePos = pos;
        if (menu instanceof ChestMenu && containerSlots > 27) {
            BlockPos partner = doubleChestPartner(level, pos);
            if (partner != null) {
                storePos = lesserPos(pos, partner);
                ContainerIndex.removeAt(dim, storePos.equals(pos) ? partner : pos);
            }
        }
        ContainerIndex.store(dim, storePos, containerTypeOrOther(level, pos), containerItemIdAt(level, storePos), contents);
        ShulkerBoxUtilsStorage.save();
    }

    static BlockPos doubleChestPartner(Level level, BlockPos pos) {
        BlockPos partner = chestPartnerFromState(level.getBlockState(pos), pos);
        if (partner != null && level.getBlockState(partner).getBlock() instanceof ChestBlock) {
            return partner.immutable();
        }
        return null;
    }

    private static BlockPos chestPartnerFromState(BlockState state, BlockPos pos) {
        if (!(state.getBlock() instanceof ChestBlock) || state.getValue(ChestBlock.TYPE) == ChestType.SINGLE) {
            return null;
        }
        Direction towardPartner = ChestBlock.getConnectedDirection(state);
        return towardPartner == null ? null : pos.relative(towardPartner);
    }

    static BlockPos lesserPos(BlockPos a, BlockPos b) {
        if (a.getX() != b.getX()) return a.getX() < b.getX() ? a : b;
        if (a.getY() != b.getY()) return a.getY() < b.getY() ? a : b;
        return a.getZ() < b.getZ() ? a : b;
    }

    static void collectNested(ItemStack stack, Contents contents, List<String> storageChain, int depth) {
        if (stack.isEmpty() || depth > MAX_NESTING_DEPTH) return;
        String id = ContainerIndex.itemToId(stack);
        contents.counts().merge(id, stack.getCount(), Integer::sum);
        contents.icons().computeIfAbsent(id, k -> stack.copyWithCount(1));
        addToChain(contents.chainsByItem().computeIfAbsent(id, k -> new ArrayList<>()), storageChain, stack.getCount());
        if (depth == MAX_NESTING_DEPTH) return;

        ItemContainerContents containerContents = stack.get(DataComponents.CONTAINER);
        BundleContents bundleContents = stack.get(DataComponents.BUNDLE_CONTENTS);
        if (containerContents == null && bundleContents == null) return;
        List<String> childChain = new ArrayList<>(storageChain);
        childChain.add(id);
        if (containerContents != null) {
            containerContents.nonEmptyItemCopyStream()
                    .forEach(nested -> collectNested(nested, contents, childChain, depth + 1));
        }
        if (bundleContents != null) {
            bundleContents.itemCopies()
                    .forEach(nested -> collectNested(nested, contents, childChain, depth + 1));
        }
    }

    private static void addToChain(List<ChainCount> chains, List<String> chain, int count) {
        for (ChainCount existing : chains) {
            if (existing.chain.equals(chain)) {
                existing.count += count;
                return;
            }
        }
        chains.add(new ChainCount(chain, count));
    }

    private static int containerSlotCount(AbstractContainerMenu menu) {
        if (menu instanceof ChestMenu chest) return chest.getRowCount() * 9;
        if (menu instanceof ShulkerBoxMenu) return 27;
        int count = menu.slots.size() - PLAYER_INVENTORY_SLOTS;
        return count < 0 || count > MAX_CONTAINER_SLOTS ? 0 : count;
    }

    static ContainerType vanillaContainerType(Block block) {
        if (block instanceof ShulkerBoxBlock) return ContainerType.SHULKER;
        if (block instanceof BarrelBlock) return ContainerType.BARREL;
        if (block instanceof ChestBlock) return ContainerType.CHEST;
        return null;
    }

    static ContainerType containerTypeAt(Level level, BlockPos pos) {
        ContainerType vanillaType = vanillaContainerType(level.getBlockState(pos).getBlock());
        if (vanillaType != null) return vanillaType;
        return level.getBlockEntity(pos) instanceof Container ? ContainerType.OTHER : null;
    }

    private static ContainerType containerTypeOrOther(Level level, BlockPos pos) {
        ContainerType type = containerTypeAt(level, pos);
        return type == null ? ContainerType.OTHER : type;
    }

    static String containerItemIdAt(Level level, BlockPos pos) {
        var item = level.getBlockState(pos).getBlock().asItem();
        return item == Items.AIR ? "" : ContainerIndex.itemToId(item);
    }

    public static void onBlockChanged(Level level, BlockPos pos, BlockState oldState, BlockState newState) {
        Block oldBlock = oldState.getBlock();
        Block newBlock = newState.getBlock();
        if (oldBlock == newBlock) return;
        Minecraft client = Minecraft.getInstance();
        if (level != client.level || !client.isSameThread()) return;

        ContainerType oldType = vanillaContainerType(oldBlock);
        boolean containerRemoved;
        if (oldType != null) {
            containerRemoved = vanillaContainerType(newBlock) != oldType;
        } else if (oldBlock instanceof EntityBlock) {
            containerRemoved = !(newBlock instanceof EntityBlock);
        } else {
            return;
        }
        if (!containerRemoved) return;

        String dim = dimensionId(level);
        boolean changed = false;
        if (oldBlock instanceof ShulkerBoxBlock && ShulkerBoxUtilsCache.ITEMS.containsKey(pos)
                && ShulkerBoxUtilsCache.inDimension(pos, dim)) {
            ShulkerBoxUtilsCache.remove(pos);
            changed = true;
        }
        if (!ContainerIndex.CONTAINERS.isEmpty()) {
            changed |= ContainerIndex.removeAt(dim, pos);
            BlockPos oldPartner = chestPartnerFromState(oldState, pos);
            if (oldPartner != null) changed |= ContainerIndex.removeAt(dim, oldPartner);
        }
        if (changed) ShulkerBoxUtilsStorage.save();
    }

    private static boolean isEntryGone(Level level, IndexedContainer container) {
        Block block = level.getBlockState(container.pos).getBlock();
        ContainerType vanillaType = vanillaContainerType(block);
        if (vanillaType != null) return vanillaType != container.type;
        return !(block instanceof EntityBlock);
    }

    public static void pruneChunk(ClientLevel level, LevelChunk chunk) {
        String dim = dimensionId(level);
        int chunkX = chunk.getPos().x();
        int chunkZ = chunk.getPos().z();
        boolean changed = false;
        for (IndexedContainer container : ContainerIndex.CONTAINERS.values()) {
            if (container.type == ContainerType.PLAYER || !container.dimension.equals(dim)) continue;
            if (!isInChunk(container.pos, chunkX, chunkZ) || !level.isLoaded(container.pos)) continue;
            if (isEntryGone(level, container)) {
                ContainerIndex.removeAt(container.dimension, container.pos);
                changed = true;
            }
        }
        for (BlockPos pos : ShulkerBoxUtilsCache.ITEMS.keySet()) {
            if (!isInChunk(pos, chunkX, chunkZ) || !level.isLoaded(pos)) continue;
            String knownDim = ShulkerBoxUtilsCache.DIMENSIONS.get(pos);
            if (knownDim != null && !knownDim.equals(dim)) continue;
            boolean shulkerPresent = level.getBlockState(pos).getBlock() instanceof ShulkerBoxBlock;
            if (knownDim == null) {
                if (shulkerPresent) {
                    ShulkerBoxUtilsCache.DIMENSIONS.put(pos, dim);
                    changed = true;
                }
            } else if (!shulkerPresent) {
                ShulkerBoxUtilsCache.remove(pos);
                changed = true;
            }
        }
        if (changed) ShulkerBoxUtilsStorage.save();
    }

    private static boolean isInChunk(BlockPos pos, int chunkX, int chunkZ) {
        return (pos.getX() >> 4) == chunkX && (pos.getZ() >> 4) == chunkZ;
    }

    public static void revalidateLoaded(Minecraft client) {
        ClientLevel level = client.level;
        if (level == null) return;
        String dim = dimensionId(level);
        boolean changed = false;
        for (IndexedContainer container : List.copyOf(ContainerIndex.CONTAINERS.values())) {
            if (container.type == ContainerType.PLAYER || !container.dimension.equals(dim)) continue;
            if (!level.isLoaded(container.pos)) continue;
            if (isEntryGone(level, container)) {
                ContainerIndex.removeAt(container.dimension, container.pos);
                changed = true;
                continue;
            }
            if (container.blockId.isEmpty()) {
                container.blockId = containerItemIdAt(level, container.pos);
                changed |= !container.blockId.isEmpty();
            }
            if (container.type == ContainerType.CHEST) {
                changed |= mergeIntoCanonicalDoubleChestEntry(level, container);
            }
        }
        if (changed) ShulkerBoxUtilsStorage.save();
    }

    private static boolean mergeIntoCanonicalDoubleChestEntry(Level level, IndexedContainer half) {
        BlockPos partner = doubleChestPartner(level, half.pos);
        if (partner == null) return false;
        BlockPos canonicalPos = lesserPos(half.pos, partner);
        String canonicalKey = ContainerIndex.keyFor(half.dimension, canonicalPos);
        if (half.key.equals(canonicalKey)) return false;

        IndexedContainer canonical = ContainerIndex.CONTAINERS.get(canonicalKey);
        Contents merged = new Contents();
        Set<String> itemIds = new HashSet<>(half.counts.keySet());
        if (canonical != null) itemIds.addAll(canonical.counts.keySet());
        for (String id : itemIds) {
            int canonicalCount = canonical != null ? canonical.counts.getOrDefault(id, 0) : 0;
            int halfCount = half.counts.getOrDefault(id, 0);
            IndexedContainer source = canonical != null && canonicalCount >= halfCount ? canonical : half;
            merged.counts().put(id, Math.max(canonicalCount, halfCount));
            putIfPresent(merged.icons(), id, source.icons.get(id));
            putIfPresent(merged.chainsByItem(), id, source.chainsByItem.get(id));
        }
        ContainerIndex.removeAt(half.dimension, half.pos);
        ContainerIndex.store(half.dimension, canonicalPos, ContainerType.CHEST, half.blockId, merged);
        return true;
    }

    private static <V> void putIfPresent(Map<String, V> map, String key, V value) {
        if (value != null) map.put(key, value);
    }

    public static void scanPlayerInventory(Minecraft client) {
        if (client.level == null || client.player == null) return;
        Inventory inventory = client.player.getInventory();
        Contents contents = new Contents();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            collectNested(inventory.getItem(i), contents, List.of(), 0);
        }
        IndexedContainer existing = ContainerIndex.CONTAINERS.get(ContainerIndex.PLAYER_KEY);
        String dim = dimensionId(client.level);
        if (existing == null && contents.counts().isEmpty()) return;
        if (existing != null && existing.dimension.equals(dim) && existing.counts.equals(contents.counts())
                && sameChains(existing.chainsByItem, contents.chainsByItem())) {
            return;
        }
        ContainerIndex.storeKey(ContainerIndex.PLAYER_KEY, dim, BlockPos.ZERO, ContainerType.PLAYER, "", contents);
        ShulkerBoxUtilsStorage.save();
    }

    private static boolean sameChains(Map<String, List<ChainCount>> a, Map<String, List<ChainCount>> b) {
        if (!a.keySet().equals(b.keySet())) return false;
        for (var entry : a.entrySet()) {
            List<ChainCount> other = b.get(entry.getKey());
            if (other.size() != entry.getValue().size()
                    || !new HashSet<>(other).equals(new HashSet<>(entry.getValue()))) {
                return false;
            }
        }
        return true;
    }

    public static String dimensionId(Level level) {
        return level.dimension().identifier().toString();
    }
}
