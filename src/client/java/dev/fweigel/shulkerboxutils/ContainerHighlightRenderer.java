package dev.fweigel.shulkerboxutils;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.fweigel.mobutils.core.client.render.WorldTextRenderer;
import dev.fweigel.shulkerboxutils.ContainerIndex.ContainerType;
import dev.fweigel.shulkerboxutils.ContainerIndex.IndexedContainer;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelSubmitContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public final class ContainerHighlightRenderer {

    private static final int OUTLINE_COLOR = 0xFFFFFFFF;
    private static final int TEXT_COLOR = 0xFFFFFFFF;
    private static final float OUTLINE_WIDTH = 5.0f;
    private static final double LABEL_BASE_Y = 1.35;
    private static final double LABEL_LINE_HEIGHT = 0.3;
    private static final double MAX_LABEL_DISTANCE = 64.0;

    private ContainerHighlightRenderer() {}

    public static void toggleMark(String containerKey, String itemId) {
        if (containerKey == null || itemId == null) return;
        IndexedContainer container = ContainerIndex.CONTAINERS.get(containerKey);
        if (container == null || container.type == ContainerType.PLAYER) return;
        ContainerIndex.MARKED_ITEMS_BY_CONTAINER.compute(containerKey, (key, marks) -> {
            Set<String> set = marks != null ? marks : ConcurrentHashMap.newKeySet();
            if (!set.remove(itemId)) set.add(itemId);
            return set.isEmpty() ? null : set;
        });
    }

    public static boolean isMarked(String containerKey, String itemId) {
        if (containerKey == null || itemId == null) return false;
        Set<String> marks = ContainerIndex.MARKED_ITEMS_BY_CONTAINER.get(containerKey);
        return marks != null && marks.contains(itemId);
    }

    public static int markCount() {
        return ContainerIndex.MARKED_ITEMS_BY_CONTAINER.values().stream().mapToInt(Set::size).sum();
    }

    public static void clear() {
        ContainerIndex.MARKED_ITEMS_BY_CONTAINER.clear();
    }

    public static void render(LevelSubmitContext context) {
        if (ContainerIndex.MARKED_ITEMS_BY_CONTAINER.isEmpty()) return;
        Level level = Minecraft.getInstance().level;
        PoseStack poseStack = context.poseStack();
        SubmitNodeCollector collector = context.submitNodeCollector();
        CameraRenderState camera = context.levelState().cameraRenderState;
        if (level == null || poseStack == null || collector == null || camera == null) return;
        String currentDim = ContainerIndexer.dimensionId(level);

        Map<String, List<IndexedContainer>> containersByBlock = new LinkedHashMap<>();
        for (String key : List.copyOf(ContainerIndex.MARKED_ITEMS_BY_CONTAINER.keySet())) {
            IndexedContainer container = ContainerIndex.CONTAINERS.get(key);
            if (container == null || container.type == ContainerType.PLAYER) {
                ContainerIndex.MARKED_ITEMS_BY_CONTAINER.remove(key);
                continue;
            }
            if (!container.dimension.equals(currentDim)) continue;
            containersByBlock.computeIfAbsent(blockKey(level, container), k -> new ArrayList<>()).add(container);
        }
        for (List<IndexedContainer> containers : containersByBlock.values()) {
            drawHighlight(context, level, poseStack, collector, camera, containers);
        }
    }

    private static String blockKey(Level level, IndexedContainer container) {
        BlockPos partner = chestPartner(level, container);
        if (partner == null) return container.key;
        return ContainerIndex.keyFor(container.dimension, ContainerIndexer.lesserPos(container.pos, partner));
    }

    private static BlockPos chestPartner(Level level, IndexedContainer container) {
        if (container.type != ContainerType.CHEST) return null;
        return ContainerIndexer.doubleChestPartner(level, container.pos);
    }

    private static void drawHighlight(LevelSubmitContext context, Level level, PoseStack poseStack,
                                      SubmitNodeCollector collector, CameraRenderState camera,
                                      List<IndexedContainer> containers) {
        List<BlockPos> positions = new ArrayList<>();
        for (IndexedContainer container : containers) {
            positions.add(container.pos);
            BlockPos partner = chestPartner(level, container);
            if (partner != null) positions.add(partner);
        }
        AABB bounds = new AABB(positions.getFirst());
        for (BlockPos pos : positions) {
            bounds = bounds.minmax(new AABB(pos));
        }

        poseStack.pushPose();
        poseStack.translate(-camera.pos.x, -camera.pos.y, -camera.pos.z);
        try {
            collector.submitShapeOutline(poseStack, Shapes.create(bounds),
                    RenderTypes.lines(), OUTLINE_COLOR, OUTLINE_WIDTH, false);
        } finally {
            poseStack.popPose();
        }

        double labelX = (bounds.minX + bounds.maxX) / 2.0;
        double labelY = bounds.maxY - 1 + LABEL_BASE_Y;
        double labelZ = (bounds.minZ + bounds.maxZ) / 2.0;
        if (camera.pos.distanceToSqr(labelX, labelY, labelZ) > MAX_LABEL_DISTANCE * MAX_LABEL_DISTANCE) return;

        Map<String, Integer> markedCounts = new LinkedHashMap<>();
        for (IndexedContainer container : containers) {
            Set<String> marks = ContainerIndex.MARKED_ITEMS_BY_CONTAINER.get(container.key);
            if (marks == null) continue;
            for (String itemId : marks) {
                int count = container.counts.getOrDefault(itemId, 0);
                if (count > 0) markedCounts.merge(itemId, count, Integer::sum);
            }
        }
        List<Map.Entry<String, Integer>> lines = new ArrayList<>(markedCounts.entrySet());
        lines.sort(Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder()));
        for (int i = 0; i < lines.size(); i++) {
            Map.Entry<String, Integer> line = lines.get(i);
            String text = String.format(Locale.ROOT, "%,d %s", line.getValue(), displayName(line.getKey(), containers));
            WorldTextRenderer.renderFloatingText(context, text, labelX, labelY + i * LABEL_LINE_HEIGHT, labelZ, TEXT_COLOR);
        }
    }

    private static String displayName(String itemId, List<IndexedContainer> containers) {
        for (IndexedContainer container : containers) {
            ItemStack icon = container.icons.get(itemId);
            if (icon != null && !icon.isEmpty()) return ContainerIndex.displayName(itemId, icon);
        }
        return ContainerIndex.displayName(itemId, ItemStack.EMPTY);
    }
}
