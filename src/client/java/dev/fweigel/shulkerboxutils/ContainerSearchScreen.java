package dev.fweigel.shulkerboxutils;

import com.mojang.blaze3d.platform.InputConstants;
import dev.fweigel.shulkerboxutils.ContainerIndex.ContainerType;
import dev.fweigel.shulkerboxutils.ContainerIndex.IndexedContainer;
import dev.fweigel.shulkerboxutils.ContainerIndex.LocationHit;
import dev.fweigel.shulkerboxutils.ContainerIndex.SearchHit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.ContainerObjectSelectionList;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

public class ContainerSearchScreen extends Screen {

    private static final int MAX_AREA_WIDTH = 560;
    private static final int SEARCH_HEIGHT = 20;
    private static final int TOP_ROW_Y = 6;
    private static final int LIST_TOP = 30;
    private static final int MARGIN = 8;
    private static final int GAP = 8;
    private static final int BOTTOM_BAR_HEIGHT = 28;
    private static final int DONE_BUTTON_WIDTH = 200;
    private static final int CLEAR_BUTTON_WIDTH = 90;
    private static final int ITEM_ROW_HEIGHT = 20;
    private static final int LOCATION_ROW_HEIGHT = 22;
    private static final int ICON_SIZE = 16;
    private static final int TEXT_LEFT = 22;
    private static final int NESTING_ICON_STRIDE = 10;
    private static final int MAX_NESTING_ICONS = 4;

    private static final int WHITE = 0xFFFFFFFF;
    private static final int GRAY = 0xFFAAAAAA;
    private static final int YELLOW = 0xFFFFFF55;
    private static final int STRIPE = 0x0DFFFFFF;
    private static final int SELECTED = 0x3AFFFFFF;
    private static final int MARKED = 0x26FFFFFF;
    private static final int UNKNOWN_CONTAINER_DOT = 0xFF9AA0A6;

    private static final DimensionIcon OVERWORLD_ICON = new DimensionIcon(
            Identifier.fromNamespaceAndPath("shulkerboxutils", "textures/gui/dim_overworld.png"), 64, 64);
    private static final DimensionIcon NETHER_ICON = new DimensionIcon(
            Identifier.fromNamespaceAndPath("shulkerboxutils", "textures/gui/dim_nether.png"), 32, 32);
    private static final DimensionIcon END_ICON = new DimensionIcon(
            Identifier.fromNamespaceAndPath("shulkerboxutils", "textures/gui/dim_end_alt.png"), 300, 300);

    private record DimensionIcon(Identifier texture, int textureWidth, int textureHeight) {}

    private EditBox searchBox;
    private ResultList itemList;
    private ResultList locationList;
    private Button clearButton;
    private int areaLeft;
    private int areaWidth;
    private int locationListLeft;
    private int locationListWidth;
    private String query = "";
    private List<SearchHit> hits = List.of();
    private String selectedItemId = null;
    private String itemListBuiltForQuery = null;
    private String locationListBuiltForItem = null;

    public ContainerSearchScreen() {
        super(Component.translatable("shulkerboxutils.search.title"));
    }

    @Override
    protected void init() {
        areaWidth = Math.min(MAX_AREA_WIDTH, width - MARGIN * 2);
        areaLeft = (width - areaWidth) / 2;

        Component hint = Component.translatable("shulkerboxutils.search.hint");
        searchBox = new EditBox(font, areaLeft, TOP_ROW_Y, areaWidth, SEARCH_HEIGHT, hint);
        searchBox.setMaxLength(64);
        searchBox.setHint(hint);
        searchBox.setValue(query);
        searchBox.setResponder(newQuery -> {
            query = newQuery;
            refreshResults();
        });
        addRenderableWidget(searchBox);
        setInitialFocus(searchBox);

        clearButton = Button.builder(Component.translatable("shulkerboxutils.search.clear_compact", 0), b -> {
                    ContainerHighlightRenderer.clear();
                    refreshResults();
                })
                .bounds(areaLeft + areaWidth - CLEAR_BUTTON_WIDTH, TOP_ROW_Y, CLEAR_BUTTON_WIDTH, SEARCH_HEIGHT)
                .tooltip(Tooltip.create(Component.translatable("shulkerboxutils.search.clear_tooltip")))
                .build();
        addRenderableWidget(clearButton);

        int listHeight = height - LIST_TOP - BOTTOM_BAR_HEIGHT - MARGIN;
        int itemListWidth = (areaWidth - GAP) * 40 / 100;
        locationListLeft = areaLeft + itemListWidth + GAP;
        locationListWidth = areaWidth - itemListWidth - GAP;

        itemList = new ResultList(minecraft, itemListWidth, listHeight, LIST_TOP, ITEM_ROW_HEIGHT);
        itemList.setX(areaLeft);
        addRenderableWidget(itemList);

        locationList = new ResultList(minecraft, locationListWidth, listHeight, LIST_TOP, LOCATION_ROW_HEIGHT);
        locationList.setX(locationListLeft);
        addRenderableWidget(locationList);

        addRenderableWidget(Button.builder(Component.translatable("gui.done"), b -> onClose())
                .bounds(areaLeft + (areaWidth - DONE_BUTTON_WIDTH) / 2, height - BOTTOM_BAR_HEIGHT + 4,
                        DONE_BUTTON_WIDTH, 20)
                .build());
        refreshResults();
    }

    private void refreshResults() {
        hits = ContainerIndex.search(query);

        List<ResultEntry> itemEntries = new ArrayList<>();
        for (SearchHit hit : hits) {
            itemEntries.add(new ItemEntry(hit, itemEntries.size() % 2 == 1));
        }
        itemList.replaceEntries(itemEntries, query.equals(itemListBuiltForQuery));
        itemListBuiltForQuery = query;

        List<ResultEntry> locationEntries = new ArrayList<>();
        SearchHit selected = selectedHit();
        if (selected != null) {
            for (LocationHit location : selected.locations()) {
                locationEntries.add(new LocationEntry(location, locationEntries.size() % 2 == 1));
            }
        }
        locationList.replaceEntries(locationEntries, Objects.equals(selectedItemId, locationListBuiltForItem));
        locationListBuiltForItem = selectedItemId;

        updateClearButton();
    }

    private void updateClearButton() {
        int marked = ContainerHighlightRenderer.markCount();
        clearButton.setVisible(marked > 0);
        clearButton.setMessage(Component.translatable("shulkerboxutils.search.clear_compact", marked));
        searchBox.setWidth(marked > 0 ? areaWidth - CLEAR_BUTTON_WIDTH - GAP : areaWidth);
    }

    private SearchHit selectedHit() {
        if (selectedItemId == null) return null;
        for (SearchHit hit : hits) {
            if (hit.itemId().equals(selectedItemId)) return hit;
        }
        return null;
    }

    private void selectItem(String itemId) {
        selectedItemId = itemId;
        refreshResults();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g) {
        super.extractRenderState(g);
        if (hits.isEmpty()) {
            String key = ContainerIndex.CONTAINERS.isEmpty()
                    ? "shulkerboxutils.search.empty"
                    : "shulkerboxutils.search.no_match";
            g.centeredText(font, Component.translatable(key), width / 2, height / 2, GRAY);
        } else if (selectedHit() == null) {
            g.centeredText(font, Component.translatable("shulkerboxutils.search.select_hint"),
                    locationListLeft + locationListWidth / 2, height / 2, GRAY);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private int centeredTextY(int rowY, int rowHeight) {
        return rowY + (rowHeight - font.lineHeight + 1) / 2;
    }

    private String truncate(String text, int maxWidth) {
        if (font.width(text) <= maxWidth) return text;
        String ellipsis = "...";
        int length = text.length();
        while (length > 0 && font.width(text.substring(0, length) + ellipsis) > maxWidth) length--;
        return text.substring(0, length) + ellipsis;
    }

    static String shortenCount(int count) {
        if (count < 1000) return Integer.toString(count);
        double thousands = count / 1000.0;
        if (thousands < 999.95) return oneDecimal(thousands) + "k";
        double millions = count / 1_000_000.0;
        if (millions < 999.95) return oneDecimal(millions) + "M";
        return oneDecimal(count / 1_000_000_000.0) + "B";
    }

    private static String oneDecimal(double value) {
        String formatted = String.format(Locale.ROOT, "%.1f", value);
        return formatted.endsWith(".0") ? formatted.substring(0, formatted.length() - 2) : formatted;
    }

    private static ItemStack containerIcon(IndexedContainer container) {
        if (container.type == ContainerType.PLAYER) return playerHead();
        ItemStack blockIcon = ContainerIndex.parseItem(container.blockId);
        if (!blockIcon.isEmpty()) return blockIcon;
        return switch (container.type) {
            case CHEST -> new ItemStack(Items.CHEST);
            case BARREL -> new ItemStack(Items.BARREL);
            case SHULKER -> new ItemStack(Items.SHULKER_BOX);
            default -> ItemStack.EMPTY;
        };
    }

    private static ItemStack playerHead() {
        ItemStack head = new ItemStack(Items.PLAYER_HEAD);
        LocalPlayer player = Minecraft.getInstance().player;
        if (player != null) head.set(DataComponents.PROFILE, player.getProfile());
        return head;
    }

    private static DimensionIcon dimensionIcon(String dimension) {
        return switch (dimension) {
            case "minecraft:overworld" -> OVERWORLD_ICON;
            case "minecraft:the_nether" -> NETHER_ICON;
            case "minecraft:the_end" -> END_ICON;
            default -> null;
        };
    }

    private class ResultList extends ContainerObjectSelectionList<ResultEntry> {
        ResultList(Minecraft minecraft, int width, int height, int y, int rowHeight) {
            super(minecraft, width, height, y, rowHeight);
            centerListVertically = false;
        }

        void replaceEntries(List<ResultEntry> entries, boolean keepScroll) {
            double scroll = keepScroll ? scrollAmount() : 0;
            clearEntries();
            entries.forEach(this::addEntry);
            setScrollAmount(scroll);
        }

        @Override
        public int getRowWidth() {
            return width - 8;
        }

        @Override
        protected int scrollBarX() {
            return getRight() - scrollbarWidth();
        }
    }

    private abstract static class ResultEntry extends ContainerObjectSelectionList.Entry<ResultEntry> {
        @Override
        public List<? extends GuiEventListener> children() {
            return List.of();
        }

        @Override
        public List<? extends NarratableEntry> narratables() {
            return List.of();
        }

        static boolean isLeftClick(MouseButtonEvent event, boolean consumed) {
            return !consumed && event.button() == InputConstants.MOUSE_BUTTON_LEFT;
        }
    }

    private class ItemEntry extends ResultEntry {
        private final SearchHit hit;
        private final boolean striped;

        ItemEntry(SearchHit hit, boolean striped) {
            this.hit = hit;
            this.striped = striped;
        }

        @Override
        public boolean mouseClicked(MouseButtonEvent event, boolean consumed) {
            if (isLeftClick(event, consumed)) {
                selectItem(hit.itemId());
                return true;
            }
            return super.mouseClicked(event, consumed);
        }

        @Override
        public void extractContent(GuiGraphicsExtractor g, boolean hovered) {
            int x = getX();
            int y = getY();
            int w = getWidth();
            int h = getHeight();
            if (hit.itemId().equals(selectedItemId)) {
                g.fill(x, y, x + w, y + h, SELECTED);
            } else if (striped) {
                g.fill(x, y, x + w, y + h, STRIPE);
            }

            g.item(hit.icon(), x + 2, y + (h - ICON_SIZE) / 2);

            int textY = centeredTextY(y, h);
            String total = shortenCount(hit.totalCount());
            int totalWidth = font.width(total);
            String name = truncate(ContainerIndex.displayName(hit.itemId(), hit.icon()),
                    w - TEXT_LEFT - totalWidth - 10);
            g.text(font, name, x + TEXT_LEFT, textY, WHITE);
            g.text(font, total, x + w - 4 - totalWidth, textY, YELLOW);
        }
    }

    private class LocationEntry extends ResultEntry {
        private final LocationHit location;
        private final boolean striped;
        private final ItemStack containerIcon;
        private final List<ItemStack> nestingIcons = new ArrayList<>();

        LocationEntry(LocationHit location, boolean striped) {
            this.location = location;
            this.striped = striped;
            this.containerIcon = containerIcon(location.container());
            List<String> chain = location.chain();
            for (int i = Math.max(0, chain.size() - MAX_NESTING_ICONS); i < chain.size(); i++) {
                ItemStack icon = ContainerIndex.parseItem(chain.get(i));
                if (!icon.isEmpty()) nestingIcons.add(icon);
            }
        }

        @Override
        public boolean mouseClicked(MouseButtonEvent event, boolean consumed) {
            if (isLeftClick(event, consumed)) {
                ContainerHighlightRenderer.toggleMark(location.container().key, selectedItemId);
                refreshResults();
                return true;
            }
            return super.mouseClicked(event, consumed);
        }

        @Override
        public void extractContent(GuiGraphicsExtractor g, boolean hovered) {
            int x = getX();
            int y = getY();
            int w = getWidth();
            int h = getHeight();
            IndexedContainer container = location.container();
            if (ContainerHighlightRenderer.isMarked(container.key, selectedItemId)) {
                g.fill(x, y, x + w, y + h, MARKED);
            } else if (striped) {
                g.fill(x, y, x + w, y + h, STRIPE);
            }

            int iconY = y + (h - ICON_SIZE) / 2;
            if (!containerIcon.isEmpty()) {
                g.item(containerIcon, x + 2, iconY);
            } else {
                int dotY = y + (h - 6) / 2;
                g.fill(x + 4, dotY, x + 10, dotY + 6, UNKNOWN_CONTAINER_DOT);
            }

            String count = shortenCount(location.count());
            int countX = x + w - 4 - font.width(count);
            int nestingWidth = nestingIcons.isEmpty() ? 0 : ICON_SIZE + (nestingIcons.size() - 1) * NESTING_ICON_STRIDE;
            int nestingLeft = countX - 6 - nestingWidth;

            boolean carried = container.type == ContainerType.PLAYER;
            DimensionIcon dimensionIcon = carried ? null : dimensionIcon(container.dimension);
            int textX = x + TEXT_LEFT;
            int textRight = (nestingIcons.isEmpty() ? countX : nestingLeft) - 6
                    - (dimensionIcon != null ? 3 + ICON_SIZE : 0);
            int textEnd = carried
                    ? drawCarriedLabel(g, textX, centeredTextY(y, h), textRight - textX)
                    : drawCoordinates(g, container.pos, textX, centeredTextY(y, h), textRight - textX);
            if (dimensionIcon != null) drawDimensionIcon(g, dimensionIcon, textEnd + 3, y, h);

            g.text(font, count, countX, centeredTextY(y, h), YELLOW);
            int nestingX = nestingLeft;
            for (ItemStack icon : nestingIcons) {
                g.item(icon, nestingX, iconY);
                nestingX += NESTING_ICON_STRIDE;
            }
        }

        private int drawCarriedLabel(GuiGraphicsExtractor g, int x, int y, int maxWidth) {
            String label = truncate(Component.translatable("shulkerboxutils.search.carried").getString(), maxWidth);
            g.text(font, label, x, y, GRAY);
            return x + font.width(label);
        }

        private int drawCoordinates(GuiGraphicsExtractor g, BlockPos pos, int x, int y, int maxWidth) {
            String coordinates = truncate(pos.getX() + ", " + pos.getY() + ", " + pos.getZ(), maxWidth);
            g.text(font, coordinates, x, y, GRAY);
            return x + font.width(coordinates);
        }

        private void drawDimensionIcon(GuiGraphicsExtractor g, DimensionIcon icon, int x, int rowY, int rowHeight) {
            int texW = icon.textureWidth();
            int texH = icon.textureHeight();
            int drawW = texW >= texH ? ICON_SIZE : Math.max(1, ICON_SIZE * texW / texH);
            int drawH = texH >= texW ? ICON_SIZE : Math.max(1, ICON_SIZE * texH / texW);
            g.blit(GuiPipeline.TEXTURED, icon.texture(), x, rowY + (rowHeight - drawH) / 2,
                    0f, 0f, drawW, drawH, texW, texH, texW, texH, -1);
        }
    }
}
