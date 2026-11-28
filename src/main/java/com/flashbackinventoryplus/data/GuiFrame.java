package com.flashbackinventoryplus.data;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * One recorded GUI tick.
 * <p>
 * A keyframe carries everything needed to reconstruct the GUI from scratch; a delta only carries
 * what changed since the previous frame (slot contents, menu data, widget fields, cursor, carried
 * stack). Replay rebuilds the state by replaying keyframes + deltas.
 */
public final class GuiFrame {

    /** Stamped with the replay tick when the action is applied (not by the recorder). */
    public int tick;
    public final boolean keyframe;
    public final boolean open;

    public final String screenClass;
    public final String menuClass;
    public final int menuId;
    public final String title;

    public final int guiWidth;
    public final int guiHeight;
    public final int guiScale;
    public final int imageWidth;
    public final int imageHeight;
    public final int leftPos;
    public final int topPos;

    public final int mouseX;
    public final int mouseY;

    public final ItemStack carried;
    public final int[] data;
    public final List<SlotData> slots;
    public final List<FieldEntry> fields;
    public final List<OfferData> offers;

    private GuiFrame(Builder b) {
        this.tick = b.tick;
        this.keyframe = b.keyframe;
        this.open = b.open;
        this.screenClass = b.screenClass;
        this.menuClass = b.menuClass;
        this.menuId = b.menuId;
        this.title = b.title;
        this.guiWidth = b.guiWidth;
        this.guiHeight = b.guiHeight;
        this.guiScale = b.guiScale;
        this.imageWidth = b.imageWidth;
        this.imageHeight = b.imageHeight;
        this.leftPos = b.leftPos;
        this.topPos = b.topPos;
        this.mouseX = b.mouseX;
        this.mouseY = b.mouseY;
        this.carried = b.carried == null ? ItemStack.EMPTY : b.carried;
        this.data = b.data == null ? new int[0] : b.data;
        this.slots = b.slots == null ? List.of() : b.slots;
        this.fields = b.fields == null ? List.of() : b.fields;
        this.offers = b.offers == null ? List.of() : b.offers;
    }

    public static GuiFrame closed(int tick) {
        Builder b = new Builder();
        b.tick = tick;
        b.open = false;
        b.keyframe = true;
        return new GuiFrame(b);
    }

    public boolean isInventoryScreen() {
        return screenClass != null && screenClass.endsWith("InventoryScreen");
    }

    // ---------------------------------------------------------------- codec

    public static GuiFrame read(RegistryFriendlyByteBuf buf) {
        Builder b = new Builder();
        b.tick = buf.readVarInt();
        b.keyframe = buf.readBoolean();
        b.open = buf.readBoolean();
        if (!b.open) {
            return new GuiFrame(b);
        }
        b.screenClass = buf.readUtf();
        b.menuClass = buf.readUtf();
        b.menuId = buf.readVarInt();
        b.title = buf.readUtf();
        b.guiWidth = buf.readVarInt();
        b.guiHeight = buf.readVarInt();
        b.guiScale = buf.readVarInt();
        b.imageWidth = buf.readVarInt();
        b.imageHeight = buf.readVarInt();
        b.leftPos = buf.readVarInt();
        b.topPos = buf.readVarInt();
        b.mouseX = buf.readVarInt();
        b.mouseY = buf.readVarInt();
        b.carried = ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);

        int dataCount = buf.readVarInt();
        int[] data = new int[dataCount];
        for (int i = 0; i < dataCount; i++) {
            data[i] = buf.readVarInt();
        }
        b.data = data;

        int slotCount = buf.readVarInt();
        List<SlotData> slots = new ArrayList<>(slotCount);
        for (int i = 0; i < slotCount; i++) {
            slots.add(SlotData.read(buf));
        }
        b.slots = slots;

        int fieldCount = buf.readVarInt();
        List<FieldEntry> fields = new ArrayList<>(fieldCount);
        for (int i = 0; i < fieldCount; i++) {
            fields.add(FieldEntry.read(buf));
        }
        b.fields = fields;

        int offerCount = buf.readVarInt();
        List<OfferData> offers = new ArrayList<>(offerCount);
        for (int i = 0; i < offerCount; i++) {
            offers.add(OfferData.read(buf));
        }
        b.offers = offers;
        return new GuiFrame(b);
    }

    public void write(RegistryFriendlyByteBuf buf) {
        buf.writeVarInt(tick);
        buf.writeBoolean(keyframe);
        buf.writeBoolean(open);
        if (!open) {
            return;
        }
        buf.writeUtf(screenClass == null ? "" : screenClass);
        buf.writeUtf(menuClass == null ? "" : menuClass);
        buf.writeVarInt(menuId);
        buf.writeUtf(title == null ? "" : title);
        buf.writeVarInt(guiWidth);
        buf.writeVarInt(guiHeight);
        buf.writeVarInt(guiScale);
        buf.writeVarInt(imageWidth);
        buf.writeVarInt(imageHeight);
        buf.writeVarInt(leftPos);
        buf.writeVarInt(topPos);
        buf.writeVarInt(mouseX);
        buf.writeVarInt(mouseY);
        ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, carried);

        buf.writeVarInt(data.length);
        for (int v : data) {
            buf.writeVarInt(v);
        }

        buf.writeVarInt(slots.size());
        for (SlotData s : slots) {
            s.write(buf);
        }

        buf.writeVarInt(fields.size());
        for (FieldEntry f : fields) {
            f.write(buf);
        }

        buf.writeVarInt(offers.size());
        for (OfferData o : offers) {
            o.write(buf);
        }
    }

    // ---------------------------------------------------------------- builder

    public static final class Builder {
        public int tick;
        public boolean keyframe;
        public boolean open = true;
        public String screenClass;
        public String menuClass;
        public int menuId;
        public String title;
        public int guiWidth;
        public int guiHeight;
        public int guiScale = 1;
        public int imageWidth;
        public int imageHeight;
        public int leftPos;
        public int topPos;
        public int mouseX;
        public int mouseY;
        public ItemStack carried = ItemStack.EMPTY;
        public int[] data = new int[0];
        public List<SlotData> slots = List.of();
        public List<FieldEntry> fields = List.of();
        public List<OfferData> offers = List.of();

        public GuiFrame build() {
            return new GuiFrame(this);
        }
    }
}
