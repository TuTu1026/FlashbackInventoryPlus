package com.flashbackinventoryplus.record;

import com.flashbackinventoryplus.compat.FlashbackBridge;
import com.flashbackinventoryplus.config.PlusConfig;
import com.flashbackinventoryplus.data.ContainerSnapshot;
import com.flashbackinventoryplus.data.FieldEntry;
import com.flashbackinventoryplus.data.GuiFrame;
import com.flashbackinventoryplus.data.KeySnapshot;
import com.flashbackinventoryplus.data.PlayerState;
import com.flashbackinventoryplus.data.SlotData;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Recording entry point: runs at the end of every client tick while Flashback is recording.
 * <p>
 * Produces GUI frames (keyframe + per-tick deltas), player state, held keys and nearby container
 * snapshots, and hands them to the {@link RecordSink} (which writes custom Flashback actions).
 */
public final class Recorder {

    public interface RecordSink {
        void gui(GuiFrame frame);

        void player(PlayerState state);

        void keys(KeySnapshot snapshot);

        void container(ContainerSnapshot snapshot);
    }

    private static Recorder instance;

    private final RecordSink sink;
    private final ContainerScanner scanner = new ContainerScanner();

    private Screen lastScreen;
    private int lastMenuId = Integer.MIN_VALUE;
    private String lastMenuClass = "";
    private boolean emittedClosed = true;

    private int tickCounter;
    private int lastKeyframeTick = Integer.MIN_VALUE;

    private List<SlotData> prevSlots = List.of();
    private Map<String, FieldEntry> prevFields = new HashMap<>();
    private int[] prevData = new int[0];
    private ItemStack prevCarried = ItemStack.EMPTY;

    private int lastPlayerHash;
    private boolean playerHashValid;
    private List<String> lastKeys = List.of();
    private Object lastRecorder;
    private boolean warnedNoRecorder;
    private boolean warnedNotReady;

    private Recorder(RecordSink sink) {
        this.sink = sink;
    }

    public static void install(RecordSink sink) {
        instance = new Recorder(sink);
    }

    public static void onClientTick() {
        if (instance != null) {
            instance.tick();
        }
    }

    /** Called when Flashback starts or stops a recording so stale sessions do not leak across runs. */
    public static void resetSession() {
        if (instance == null) {
            return;
        }
        instance.lastScreen = null;
        instance.lastMenuId = Integer.MIN_VALUE;
        instance.lastMenuClass = "";
        instance.emittedClosed = true;
        instance.prevSlots = List.of();
        instance.prevFields = new HashMap<>();
        instance.prevData = new int[0];
        instance.prevCarried = ItemStack.EMPTY;
        instance.lastKeyframeTick = Integer.MIN_VALUE;
        instance.playerHashValid = false;
        instance.lastKeys = List.of();
        instance.scanner.reset();
    }

    private void tick() {
        if (FlashbackBridge.isInReplay()) {
            return;
        }
        Object recorder = FlashbackBridge.recorder();
        if (recorder == null) {
            if (!warnedNoRecorder) {
                warnedNoRecorder = true;
                com.flashbackinventoryplus.FlashbackInventoryPlus.LOGGER.info(
                        "[FlashbackInventory+] no Flashback recorder object yet (RECORDER is null)");
            }
            lastRecorder = null;
            return;
        }
        if (recorder != lastRecorder) {
            // A brand new recording session: never carry the previous screen/keyframe over.
            lastRecorder = recorder;
            warnedNoRecorder = false;
            warnedNotReady = false;
            resetSession();
        }
        if (!FlashbackBridge.readyToWrite(recorder) || FlashbackBridge.isPaused(recorder)) {
            if (!warnedNotReady) {
                warnedNotReady = true;
                com.flashbackinventoryplus.FlashbackInventoryPlus.LOGGER.info(
                        "[FlashbackInventory+] recorder present but not writable yet (ready={} paused={})",
                        FlashbackBridge.readyToWrite(recorder), FlashbackBridge.isPaused(recorder));
            }
            return;
        }
        warnedNotReady = false;
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null) {
            return;
        }
        tickCounter++;
        recordKeys();
        if (!PlusConfig.get().recordGui) {
            return;
        }

        recordScreen(minecraft, player);
        recordPlayer(player);

        if (tickCounter % 10 == 0 && PlusConfig.get().recordContainers) {
            try {
                scanner.scan(minecraft.level, player, sink);
            } catch (Throwable t) {
                if (PlusConfig.get().debugLog) {
                    com.flashbackinventoryplus.FlashbackInventoryPlus.LOGGER.warn("container scan failed", t);
                }
            }
        }
    }

    // ------------------------------------------------------------------ GUI

    private void recordScreen(Minecraft minecraft, LocalPlayer player) {
        Screen screen = minecraft.screen;
        if (screen == null) {
            if (!emittedClosed) {
                sink.gui(GuiFrame.closed(0));
                emittedClosed = true;
            }
            lastScreen = null;
            lastMenuId = Integer.MIN_VALUE;
            lastMenuClass = "";
            prevSlots = List.of();
            prevFields = new HashMap<>();
            prevData = new int[0];
            prevCarried = ItemStack.EMPTY;
            return;
        }
        emittedClosed = false;

        MenuCapture.Result menu = MenuCapture.capture(screen, player);
        boolean newSession = screen != lastScreen
                || menu.menuId() != lastMenuId
                || !menu.menuClass().equals(lastMenuClass);
        int interval = Math.max(5, PlusConfig.get().keyframeIntervalTicks);
        boolean keyframe = newSession || tickCounter - lastKeyframeTick >= interval;
        if (newSession) {
            com.flashbackinventoryplus.FlashbackInventoryPlus.LOGGER.info(
                    "[FlashbackInventory+] recording GUI: {} (menu {})",
                    screen.getClass().getSimpleName(), menu.menuClass());
        }

        List<FieldEntry> capturedFields = StateCapture.captureScreen(screen);
        capturedFields.addAll(StateCapture.captureMenu(menu.menuClass().isEmpty() ? null : currentMenu(player, screen)));

        GuiFrame.Builder builder = new GuiFrame.Builder();
        builder.keyframe = keyframe;
        builder.screenClass = screen.getClass().getName();
        builder.menuClass = menu.menuClass();
        builder.menuId = menu.menuId();
        builder.title = safeTitle(screen);
        builder.guiWidth = minecraft.getWindow().getGuiScaledWidth();
        builder.guiHeight = minecraft.getWindow().getGuiScaledHeight();
        builder.guiScale = (int) Math.round(minecraft.getWindow().getGuiScale());
        builder.imageWidth = menu.imageWidth() > 0 ? menu.imageWidth() : screen.width;
        builder.imageHeight = menu.imageHeight() > 0 ? menu.imageHeight() : screen.height;
        builder.leftPos = menu.leftPos();
        builder.topPos = menu.topPos();
        builder.mouseX = scaledMouseX(minecraft);
        builder.mouseY = scaledMouseY(minecraft);
        builder.carried = menu.carried();

        if (keyframe) {
            builder.slots = menu.slots();
            builder.fields = capturedFields;
            builder.data = menu.data();
            builder.offers = MenuCapture.captureOffers(currentMenu(player, screen));
            prevSlots = menu.slots();
            prevFields = index(capturedFields);
            prevData = menu.data();
            prevCarried = menu.carried();
            lastKeyframeTick = tickCounter;
        } else {
            List<SlotData> changed = new ArrayList<>();
            for (SlotData slot : menu.slots()) {
                SlotData previous = findSlot(prevSlots, slot.index());
                if (previous == null || !slot.sameAs(previous)) {
                    changed.add(slot);
                }
            }
            builder.slots = changed;
            List<FieldEntry> changedFields = new ArrayList<>();
            Map<String, FieldEntry> captured = new HashMap<>();
            for (FieldEntry entry : capturedFields) {
                captured.put(entry.path(), entry);
                FieldEntry previous = prevFields.get(entry.path());
                if (previous == null || !entry.sameAs(previous)) {
                    changedFields.add(entry);
                }
            }
            for (String gone : prevFields.keySet()) {
                if (!captured.containsKey(gone)) {
                    // field disappeared (widget removed); nothing to write, restore keeps last value
                    changedFields.add(new FieldEntry(gone, FieldEntry.STRING, ""));
                }
            }
            builder.fields = changedFields;
            builder.data = java.util.Arrays.equals(prevData, menu.data()) ? new int[0] : menu.data();
            prevSlots = mergeSlots(prevSlots, menu.slots());
            prevFields = captured;
            prevData = menu.data();
            prevCarried = menu.carried();
        }

        sink.gui(builder.build());
        lastScreen = screen;
        lastMenuId = menu.menuId();
        lastMenuClass = menu.menuClass();
    }

    /** The menu object for generic field capture (may be null for non-container screens). */
    private static net.minecraft.world.inventory.AbstractContainerMenu currentMenu(LocalPlayer player, Screen screen) {
        return MenuCapture.menuOf(screen, player);
    }

    private static String safeTitle(Screen screen) {
        try {
            return screen.getTitle() == null ? "" : screen.getTitle().getString();
        } catch (Throwable t) {
            return "";
        }
    }

    private static int scaledMouseX(Minecraft minecraft) {
        double x = minecraft.mouseHandler.xpos();
        return (int) (x * minecraft.getWindow().getGuiScaledWidth() / Math.max(1, minecraft.getWindow().getScreenWidth()));
    }

    private static int scaledMouseY(Minecraft minecraft) {
        double y = minecraft.mouseHandler.ypos();
        return (int) (y * minecraft.getWindow().getGuiScaledHeight() / Math.max(1, minecraft.getWindow().getScreenHeight()));
    }

    private static Map<String, FieldEntry> index(List<FieldEntry> entries) {
        Map<String, FieldEntry> map = new HashMap<>();
        for (FieldEntry e : entries) {
            map.put(e.path(), e);
        }
        return map;
    }

    private static SlotData findSlot(List<SlotData> slots, int index) {
        for (SlotData s : slots) {
            if (s.index() == index) {
                return s;
            }
        }
        return null;
    }

    private static List<SlotData> mergeSlots(List<SlotData> previous, List<SlotData> current) {
        List<SlotData> merged = new ArrayList<>(current.size());
        for (SlotData s : current) {
            merged.add(s);
        }
        return merged;
    }

    // ------------------------------------------------------------------ player / keys

    private void recordPlayer(LocalPlayer player) {
        PlayerState state = PlayerCapture.capture(player);
        int hash = PlayerCapture.hash(state);
        if (!playerHashValid || hash != lastPlayerHash) {
            playerHashValid = true;
            lastPlayerHash = hash;
            sink.player(state);
        }
    }

    void recordKeys() {
        if (!PlusConfig.get().recordKeys) {
            return;
        }
        List<String> keys = InputCapture.keysDown();
        if (!keys.equals(lastKeys)) {
            lastKeys = keys;
            sink.keys(new KeySnapshot(keys, System.currentTimeMillis()));
        }
    }
}
