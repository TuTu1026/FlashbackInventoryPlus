package com.flashbackinventoryplus.store;

import com.flashbackinventoryplus.data.FieldEntry;
import com.flashbackinventoryplus.data.GuiFrame;
import com.flashbackinventoryplus.data.OfferData;
import com.flashbackinventoryplus.data.SlotData;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Mutable, reconstructed GUI state at a given replay tick. */
public final class GuiState {

    public boolean open = true;
    public String screenClass = "";
    public String menuClass = "";
    public int menuId;
    public String title = "";

    public int guiWidth;
    public int guiHeight;
    public int guiScale = 2;
    public int imageWidth;
    public int imageHeight;
    public int leftPos;
    public int topPos;

    public int mouseX;
    public int mouseY;
    public ItemStack carried = ItemStack.EMPTY;
    public int[] data = new int[0];

    public List<SlotData> slots = new ArrayList<>();
    public List<OfferData> offers = new ArrayList<>();
    public Map<String, FieldEntry> fields = new LinkedHashMap<>();

    /** Identity of the recording session this state belongs to (used to decide when to rebuild). */
    public int sessionStartTick = -1;

    public void apply(GuiFrame frame) {
        if (frame.keyframe) {
            String previousClass = this.screenClass;
            this.screenClass = frame.screenClass == null ? "" : frame.screenClass;
            this.menuClass = frame.menuClass == null ? "" : frame.menuClass;
            this.menuId = frame.menuId;
            this.title = frame.title == null ? "" : frame.title;
            this.imageWidth = frame.imageWidth;
            this.imageHeight = frame.imageHeight;
            this.slots = new ArrayList<>(frame.slots);
            this.offers = new ArrayList<>(frame.offers);
            // The click that opened the screen rides on the frame before it, and a keyframe replaces
            // the whole field map. Carry the click across the keyframe, otherwise it is dropped at
            // exactly the moment the screen it created becomes current.
            FieldEntry carriedClick = this.fields.get("screen.__click");
            this.fields = new LinkedHashMap<>();
            for (FieldEntry f : frame.fields) {
                this.fields.put(f.path(), f);
            }
            if (carriedClick != null && !this.fields.containsKey("screen.__click")) {
                this.fields.put("screen.__click", carriedClick);
            }
            // A periodic keyframe is not a new session: only a different screen class (or the very
            // first keyframe of a freshly reconstructed state) starts one. Without this every 40-tick
            // keyframe looked like a new session and the rebuilt Screen was thrown away and re-created
            // twice a second - which is why a replayed book page only ever showed its text in jumps.
            if (sessionStartTick < 0 || !previousClass.equals(this.screenClass)) {
                this.sessionStartTick = frame.tick;
            }
        } else {
            this.menuId = frame.menuId;
            for (SlotData s : frame.slots) {
                replaceSlot(s);
            }
            for (FieldEntry f : frame.fields) {
                this.fields.put(f.path(), f);
            }
        }
        this.open = frame.open;
        this.guiWidth = frame.guiWidth;
        this.guiHeight = frame.guiHeight;
        this.guiScale = frame.guiScale <= 0 ? 2 : frame.guiScale;
        this.leftPos = frame.leftPos;
        this.topPos = frame.topPos;
        this.mouseX = frame.mouseX;
        this.mouseY = frame.mouseY;
        this.carried = frame.carried == null ? ItemStack.EMPTY : frame.carried.copy();
        if (frame.data.length > 0) {
            // An empty array means "unchanged" on a delta; only the keyframe clears the values.
            this.data = frame.data;
        }
    }

    private void replaceSlot(SlotData incoming) {
        for (int i = 0; i < slots.size(); i++) {
            if (slots.get(i).index() == incoming.index()) {
                slots.set(i, incoming);
                return;
            }
        }
        slots.add(incoming);
    }

    public FieldEntry field(String path) {
        return fields.get(path);
    }

    public boolean fieldBool(String path, boolean fallback) {
        FieldEntry f = fields.get(path);
        if (f == null) {
            return fallback;
        }
        return Boolean.parseBoolean(f.value());
    }

    public int fieldInt(String path, int fallback) {
        FieldEntry f = fields.get(path);
        if (f == null) {
            return fallback;
        }
        try {
            return Integer.parseInt(f.value());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
