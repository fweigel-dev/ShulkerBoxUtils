package dev.fweigel.shulkerboxutils;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.core.NonNullList;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

public class ShulkerBoxTooltipComponent implements ClientTooltipComponent {

    private static final Identifier TEXTURE =
            Identifier.withDefaultNamespace("textures/gui/container/shulker_box.png");

    private static final int COLS        = 9;
    private static final int ROWS        = 3;
    private static final int SLOT_SIZE   = 18;
    private static final int WIDTH       = 176;
    private static final int H_TOP       = 7;
    private static final int H_GRID      = ROWS * SLOT_SIZE;
    private static final int H_BOTTOM    = 7;
    private static final int TEX_V_BOT   = 160;
    private static final int ITEM_LEFT   = 8;
    private static final int ITEM_TOP    = H_TOP + 1;
    private static final int BOTTOM_PAD  = 3;
    private static final int TEX_SIZE    = 256;

    private final NonNullList<ItemStack> items;

    public ShulkerBoxTooltipComponent(ShulkerBoxTooltipData data) {
        this.items = data.items();
    }

    @Override
    public int getWidth(Font font) {
        return WIDTH;
    }

    @Override
    public int getHeight(Font font) {
        return H_TOP + H_GRID + H_BOTTOM + BOTTOM_PAD;
    }

    @Override
    public void extractImage(Font font, int x, int y, int width, int height, GuiGraphicsExtractor graphics) {
        graphics.blit(GuiPipeline.TEXTURED, TEXTURE,
                x, y, 0f, 0f, WIDTH, H_TOP, TEX_SIZE, TEX_SIZE);

        graphics.blit(GuiPipeline.TEXTURED, TEXTURE,
                x, y + H_TOP, 0f, 17f, WIDTH, H_GRID, TEX_SIZE, TEX_SIZE);

        graphics.blit(GuiPipeline.TEXTURED, TEXTURE,
                x, y + H_TOP + H_GRID, 0f, (float) TEX_V_BOT, WIDTH, H_BOTTOM, TEX_SIZE, TEX_SIZE);

        for (int i = 0; i < items.size(); i++) {
            ItemStack stack = items.get(i);
            if (stack.isEmpty()) continue;
            int col = i % COLS;
            int row = i / COLS;
            int itemX = x + ITEM_LEFT + col * SLOT_SIZE;
            int itemY = y + ITEM_TOP  + row * SLOT_SIZE;
            graphics.item(stack, itemX, itemY);
            graphics.itemDecorations(font, stack, itemX, itemY);
        }
    }
}
