package com.flashbackinventoryplus.record;

import com.flashbackinventoryplus.compat.FlashbackBridge;
import com.flashbackinventoryplus.config.PlusConfig;
import com.flashbackinventoryplus.data.ContainerSnapshot;
import com.flashbackinventoryplus.data.DeathInfo;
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

        /** One tick's worth of 60 Hz cursor samples, interleaved x,y. */
        void mouse(float[] trace);

        /**
         * One tick's worth of 60 Hz shoulder camera samples, interleaved x, y, z, yaw, pitch. Written
         * only while the shoulder perspective was active; absent otherwise.
         */
        void camera(double[] trace);

        /** The recorded player's death: message + hardcore flag, written once. */
        void death(DeathInfo info);

        /** The {@code /title} overlay: main title, subtitle, timings and remaining display time. */
        void title(com.flashbackinventoryplus.data.TitleData data);

        /** HUD text above the hotbar: action bar line plus the recent-chat block. */
        void hudText(com.flashbackinventoryplus.data.HudTextData data);

        /** One short UI sound fired this tick (button click feedback). */
        void sound(com.flashbackinventoryplus.data.SoundData data);

        /**
         * One client-local sound with its world position (hurt, death, pickup, level-up...). These are
         * played by the local client through {@code ClientLevel.playLocalSound}, so the packet stream
         * never carries them and the replay has to restore them itself.
         */
        void localSound(com.flashbackinventoryplus.data.LocalSoundData data);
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
    private boolean deathRecorded;
    private com.flashbackinventoryplus.data.TitleData lastTitle;
    private boolean titleValid;
    private com.flashbackinventoryplus.data.HudTextData lastHudText;
    private boolean hudTextValid;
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

    /**
     * Whether a recording is currently open and writable. The sound mixin uses this instead of the
     * per-tick state so a click can be captured the moment it happens, without a tick in between.
     */
    public static boolean recordingArmed() {
        if (FlashbackBridge.isInReplay()) {
            return false;
        }
        Object recorder = FlashbackBridge.recorder();
        return recorder != null && FlashbackBridge.readyToWrite(recorder) && !FlashbackBridge.isPaused(recorder);
    }

    private static int rawSoundLogged = 0;

    /**
     * Explicit UI feedback events that belong to an open screen. These are the only sounds Flashback
     * does not replay on its own, because the rebuilt screens are never actually pressed; everything
     * else (block/entity/ambient/step/footstep/dispenser/lever/wandering trader...) is world audio
     * that Flashback's own replay restores, so recording it here just doubles the layer and makes a
     * neutral/blocks-source world sound sound like a button click.
     */
    private static final java.util.Set<String> KNOWN_UI_SOUNDS = java.util.Set.of(
            "minecraft:ui.button.click",
            "minecraft:ui.toast.in",
            "minecraft:ui.toast.out",
            "minecraft:ui.toast.slide",
            "minecraft:item.book.page_turn",
            "minecraft:ui.cartography_table.take_result",
            "minecraft:ui.loom.take_result",
            "minecraft:ui.smithing_table.take_result",
            "minecraft:ui.stonecutter.take_result");

    /** Called from the sound mixin: captures a UI button click for the recording. */
    public static void onSound(net.minecraft.client.resources.sounds.SoundInstance instance) {
        if (!recordingArmed() || instance == null || instance.getLocation() == null) {
            return;
        }
        String location = instance.getLocation().toString();
        net.minecraft.sounds.SoundSource source = null;
        try {
            source = instance.getSource();
        } catch (Throwable ignored) {
        }
        boolean relative = false;
        try {
            relative = instance.isRelative();
        } catch (Throwable ignored) {
        }
        boolean knownUi = KNOWN_UI_SOUNDS.contains(location);
        // A GUI feedback sound is one that goes through forUI(): MASTER source, non-positional
        // (relative), or an explicit UI event. The open-screen test alone is dropped: it let every
        // ambient world sound that happened to fire behind an open panel through.
        boolean guiSound = source == net.minecraft.sounds.SoundSource.MASTER || relative || knownUi;
        if (!guiSound) {
            if (com.flashbackinventoryplus.config.PlusConfig.get().debugLog && rawSoundLogged < 30) {
                rawSoundLogged++;
                com.flashbackinventoryplus.FlashbackInventoryPlus.LOGGER.info(
                        "[FlashbackInventory+] world sound skipped: source={} relative={} location={}",
                        source, relative, location);
            }
            return;
        }
        // At the SoundManager.play HEAD the resolved Sound is not bound yet, so getVolume()/getPitch()
        // multiply by sound.getVolume().sample(random) on a null Sound and NPE. Read the base
        // volume/pitch fields straight off the instance instead, falling back to 1.0f.
        float volume = readBaseFloat(instance, 0, 1.0f);
        float pitch = readBaseFloat(instance, 1, 1.0f);
        if (volume <= 0.0f || pitch <= 0.0f) {
            com.flashbackinventoryplus.FlashbackInventoryPlus.LOGGER.info(
                    "[FlashbackInventory+] sound skipped zero volume/pitch: vol={} pitch={} {}", volume, pitch, location);
            return;
        }
        com.flashbackinventoryplus.FlashbackInventoryPlus.LOGGER.info(
                "[FlashbackInventory+] captured sound: vol={} pitch={} {}", volume, pitch, location);
        sinkSafe().sound(new com.flashbackinventoryplus.data.SoundData(
                location, volume, pitch));
    }

    /**
     * Called from the local-sound mixin on {@code ClientLevel.playLocalSound}, i.e. for the sounds the
     * local client plays for itself: hurt, death, pickup, level-up, the {@code /title} chime.
     *
     * <p>While recording these are written to their own channel with their world position. While a
     * replay is running the same call is used in reverse: the sound is handed to the controller so it
     * can tell that the replay already produced this sound by itself and skip its own copy instead of
     * stacking a second one on top.</p>
     */
    public static void onLocalSound(net.minecraft.sounds.SoundEvent sound,
                                    net.minecraft.sounds.SoundSource source,
                                    float volume, float pitch,
                                    double x, double y, double z) {
        if (sound == null) {
            return;
        }
        String location = sound.getLocation().toString();
        if (com.flashbackinventoryplus.compat.FlashbackBridge.isInReplay()) {
            com.flashbackinventoryplus.replay.ReplayGuiController.noteReplayedLocalSound(location);
            return;
        }
        if (!recordingArmed()) {
            return;
        }
        if (volume <= 0.0f || pitch <= 0.0f) {
            return;
        }
        if (com.flashbackinventoryplus.config.PlusConfig.get().debugLog && localSoundLogged < 40) {
            localSoundLogged++;
            com.flashbackinventoryplus.FlashbackInventoryPlus.LOGGER.info(
                    "[FlashbackInventory+] captured local sound: {} source={} vol={} pitch={} at {},{},{}",
                    location, source, volume, pitch,
                    String.format(java.util.Locale.ROOT, "%.2f", x),
                    String.format(java.util.Locale.ROOT, "%.2f", y),
                    String.format(java.util.Locale.ROOT, "%.2f", z));
        }
        sinkSafe().localSound(new com.flashbackinventoryplus.data.LocalSoundData(
                location, source == null ? 0 : source.ordinal(), volume, pitch, x, y, z));
    }

    private static int localSoundLogged = 0;

    /**
     * Reads the read-only book's current page. Match by intermediary name first, then Mojang name,
     * then fall back to "first non-static int that is not the cached-page field". Runtime mappings
     * can expose either naming scheme, so a single name lookup silently returns nothing and the
     * page falls back to 0 (the replay then stays stuck on page one).
     */
    private static int readBookCurrentPage(Object screen) {
        try {
            for (String name : new String[]{"field_17119", "currentPage"}) {
                java.lang.reflect.Field f =
                        com.flashbackinventoryplus.util.Reflect.findField(screen.getClass(), name);
                if (f != null) {
                    f.setAccessible(true);
                    return f.getInt(screen);
                }
            }
        } catch (Throwable ignored) {
            // fall through to the type scan
        }
        try {
            for (Class<?> c = screen.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                    if (f.getType() != int.class || java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
                        continue;
                    }
                    String n = f.getName();
                    if (n.equals("field_17121") || n.equals("cachedPage")) {
                        continue;
                    }
                    f.setAccessible(true);
                    return f.getInt(screen);
                }
            }
        } catch (Throwable ignored) {
            // keep default 0
        }
        return 0;
    }

    /** Reads the ordinal-th declared {@code float} field off the instance (base volume / pitch),
     *  bypassing the resolved-Sound-dependent getters that NPE before resolution. */
    private static float readBaseFloat(Object instance, int ordinal, float fallback) {
        try {
            int seen = 0;
            for (Class<?> c = instance.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                    if (f.getType() != float.class || java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
                        continue;
                    }
                    if (seen == ordinal) {
                        f.setAccessible(true);
                        return f.getFloat(instance);
                    }
                    seen++;
                }
            }
        } catch (Throwable ignored) {
        }
        return fallback;
    }

    private static RecordSink sinkSafe() {
        return instance == null ? NOOP : instance.sink;
    }

    private static final RecordSink NOOP = new RecordSink() {
        @Override public void gui(com.flashbackinventoryplus.data.GuiFrame frame) {
        }

        @Override public void player(PlayerState state) {
        }

        @Override public void keys(KeySnapshot snapshot) {
        }

        @Override public void container(com.flashbackinventoryplus.data.ContainerSnapshot snapshot) {
        }

        @Override public void mouse(float[] trace) {
        }

        @Override public void camera(double[] trace) {
        }

        @Override public void death(com.flashbackinventoryplus.data.DeathInfo info) {
        }

        @Override public void title(com.flashbackinventoryplus.data.TitleData data) {
        }

        @Override public void hudText(com.flashbackinventoryplus.data.HudTextData data) {
        }

        @Override public void sound(com.flashbackinventoryplus.data.SoundData data) {
        }

        @Override public void localSound(com.flashbackinventoryplus.data.LocalSoundData data) {
        }
    };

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
        instance.deathRecorded = false;
        instance.lastHudText = null;
        instance.hudTextValid = false;
        instance.lastTitle = null;
        instance.titleValid = false;
        rawSoundLogged = 0;
        localSoundLogged = 0;
        instance.scanner.reset();
    }

    private void tick() {
        if (FlashbackBridge.isInReplay()) {
            MouseSampler.setArmed(false);
            CameraSampler.setArmed(false);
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
            MouseSampler.setArmed(false);
            CameraSampler.setArmed(false);
            return;
        }
        if (recorder != lastRecorder) {
            // A brand new recording session: never carry the previous screen/keyframe over.
            lastRecorder = recorder;
            warnedNoRecorder = false;
            warnedNotReady = false;
            MouseSampler.reset();
            CameraSampler.reset();
            resetSession();
        }
        // Armed = "a recording exists and can be written to". Deliberately independent of isPaused:
        // the pause-screen override (ScreenPauseMixin) has to be able to un-pause the world, and it
        // is exactly during a paused, still-armed recording that this matters.
        MouseSampler.setArmed(FlashbackBridge.readyToWrite(recorder));
        // The shoulder camera trace is armed on the same schedule as the cursor trace: a recording
        // that cannot be written to must not keep sampling either.
        CameraSampler.setArmed(FlashbackBridge.readyToWrite(recorder));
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
        // Only survival (hardcore included) and adventure recordings carry GUI data. Creative has
        // its own tabbed inventory that can't be rebuilt faithfully, and a spectator never opens
        // containers the viewer would care about.
        net.minecraft.world.level.GameType mode = minecraft.gameMode == null
                ? null
                : minecraft.gameMode.getPlayerMode();
        boolean guiRecording = mode == null || mode == net.minecraft.world.level.GameType.SURVIVAL
                || mode == net.minecraft.world.level.GameType.ADVENTURE;
        if (guiRecording) {
            recordKeys();
            flushCursor();
            // Camera fidelity does not depend on the GUI: a survival recording is the normal case,
            // but a creative session is still worth replaying with the exact shoulder view.
            flushCamera();
            if (PlusConfig.get().recordText) {
                recordTitle();
                recordHudText();
            }
        }
        if (!PlusConfig.get().recordGui || !guiRecording) {
            return;
        }

        recordScreen(minecraft, player);
        recordPlayer(player);
        recordDeath(player);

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
            // A screen that closed mid-drag leaves a half-finished sweep behind; drop it.
            com.flashbackinventoryplus.record.DragCapture.reset();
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
        captureHorseAttachments(currentMenu(player, screen), capturedFields);
        captureBookView(screen, capturedFields);
        captureRecipeBook(screen, capturedFields);
        // The click that opened (or re-opened) whatever is on screen now. A mod screen whose contents
        // are computed from the client-side index cannot be rebuilt from fields; this is the only
        // trace that lets the replay ask the mod to build it again.
        String click = ClickTrace.poll();
        if (click != null) {
            capturedFields.add(new FieldEntry("screen.__click", FieldEntry.STRING,
                    tickCounter + "|" + click));
            com.flashbackinventoryplus.FlashbackInventoryPlus.LOGGER.info(
                    "[FlashbackInventory+] attached click {} to tick {} on {}", click, tickCounter,
                    screen.getClass().getName());
        }

        // A drag-split sweep rides along as a synthetic field: the replay needs the order in which the
        // slots were touched, which is not derivable from any slot contents.
        // Two forms are written:
        //   screen.__dragLive  - the sweep as it stands at this tick, while the button is still down.
        //                        The menu only sees the gesture on release, so this is the only way the
        //                        replay can show the split progressing instead of appearing afterwards.
        //   screen.__dragSlots - the finished sweep, kept for older recordings and for exact final order.
        String dragLive = com.flashbackinventoryplus.record.DragCapture.snapshot();
        if (dragLive != null) {
            capturedFields.add(new FieldEntry("screen.__dragLive", FieldEntry.STRING, dragLive));
        }
        String dragSweep = com.flashbackinventoryplus.record.DragCapture.takePending();
        if (dragSweep != null) {
            capturedFields.add(new FieldEntry("screen.__dragSlots", FieldEntry.STRING, dragSweep));
        }

        // Stonecutter recipe results cannot be recomputed reliably in a replay world, so record the
        // result stacks as synthetic slots (index >= 1000) alongside the selected index.
        List<SlotData> baseSlots = new ArrayList<>(menu.slots());
        captureStonecutter(currentMenu(player, screen), baseSlots, capturedFields);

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
            builder.slots = baseSlots;
            builder.fields = capturedFields;
            builder.data = menu.data();
            builder.offers = MenuCapture.captureOffers(currentMenu(player, screen));
            prevSlots = baseSlots;
            prevFields = index(capturedFields);
            prevData = menu.data();
            prevCarried = menu.carried();
            lastKeyframeTick = tickCounter;
        } else {
            List<SlotData> changed = new ArrayList<>();
            for (SlotData slot : baseSlots) {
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
            prevSlots = mergeSlots(prevSlots, baseSlots);
            prevFields = captured;
            prevData = menu.data();
            prevCarried = menu.carried();
        }

        GuiFrame built = builder.build();
        if (com.flashbackinventoryplus.config.PlusConfig.get().debugLog) {
            int synthetic = 0;
            for (SlotData s : built.slots) {
                if (s.index() >= 1000) {
                    synthetic++;
                }
            }
            if (synthetic > 0 || built.menuClass.endsWith("StonecutterMenu")) {
                com.flashbackinventoryplus.FlashbackInventoryPlus.LOGGER.info(
                        "[FlashbackInventory+] gui frame slots={} synthetic={} keyframe={} menu={}",
                        built.slots.size(), synthetic, built.keyframe, built.menuClass);
            }
        }
        sink.gui(built);
        lastScreen = screen;
        lastMenuId = menu.menuId();
        lastMenuClass = menu.menuClass();
    }

    /** The menu object for generic field capture (may be null for non-container screens). */
    private static net.minecraft.world.inventory.AbstractContainerMenu currentMenu(LocalPlayer player, Screen screen) {
        return MenuCapture.menuOf(screen, player);
    }

    /**
     * Horse / donkey / mule / llama inventory menus bind the screen to a living entity and to an
     * inventory column count that the rebuilt menu needs on the replay side. Vanilla has no slot
     * carrying that identity, so it rides the ordinary field channel as synthetic entries.
     */
    private static void captureHorseAttachments(net.minecraft.world.inventory.AbstractContainerMenu menu,
                                                List<FieldEntry> out) {
        if (!(menu instanceof net.minecraft.world.inventory.HorseInventoryMenu)) {
            return;
        }
        String uuid = "";
        for (Class<?> c = menu.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                if (!net.minecraft.world.entity.animal.horse.AbstractHorse.class.isAssignableFrom(f.getType())) {
                    continue;
                }
                try {
                    f.setAccessible(true);
                    Object value = f.get(menu);
                    if (value instanceof net.minecraft.world.entity.animal.horse.AbstractHorse horse) {
                        uuid = horse.getUUID().toString();
                    }
                } catch (Throwable ignored) {
                    // a private field we cannot read leaves the uuid empty
                }
            }
        }
        // Slots: saddle + armor + columns*3 chest slots, then the 36 player slots.
        int columns = Math.max(0, (menu.slots.size() - 36 - 2) / 3);
        out.add(new FieldEntry("menu.__horseUuid", FieldEntry.STRING, uuid));
        out.add(new FieldEntry("menu.__columns", FieldEntry.INT, String.valueOf(columns)));
    }

    /**
     * Read-only book screen (lectern / written book in hand) keeps its pages in a {@code BookAccess}
     * record the generic reflection skips. Pull the page texts and the current page out explicitly so
     * the replay can rebuild the real screen instead of falling back to an empty shim.
     */
    private static void captureBookView(Screen screen, List<FieldEntry> out) {
        // LecternScreen extends BookViewScreen; its simple name differs, so match by superclass.
        boolean bookView = screen instanceof net.minecraft.client.gui.screens.inventory.BookViewScreen;
        if (!bookView) {
            return;
        }
        try {
            Object access = null;
            Class<?> bookAccessType = net.minecraft.client.gui.screens.inventory.BookViewScreen.BookAccess.class;
            for (Class<?> c = screen.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                    if (bookAccessType.isAssignableFrom(f.getType())) {
                        f.setAccessible(true);
                        access = f.get(screen);
                    }
                }
            }
            if (access == null) {
                return;
            }
            // The record accessor (`pages()`) is remapped to an intermediary method name at runtime,
            // so a reflective `getMethod("pages")` never resolves; read the single List field instead.
            @SuppressWarnings("unchecked")
            List<net.minecraft.network.chat.Component> pageList = null;
            for (java.lang.reflect.Field f : access.getClass().getDeclaredFields()) {
                if (java.util.List.class.isAssignableFrom(f.getType())) {
                    f.setAccessible(true);
                    pageList = (List<net.minecraft.network.chat.Component>) f.get(access);
                    break;
                }
            }
            List<String> texts = new ArrayList<>();
            if (pageList != null) {
                for (net.minecraft.network.chat.Component page : pageList) {
                    texts.add(page == null ? "" : page.getString());
                }
            }
            com.flashbackinventoryplus.FlashbackInventoryPlus.LOGGER.info(
                    "[FlashbackInventory+] captured book pages: {}", texts.size());
            out.add(new FieldEntry("screen.__bookPages", FieldEntry.STRING_LIST,
                    String.join("\u0001", texts)));
            int currentPage = readBookCurrentPage(screen);
            com.flashbackinventoryplus.FlashbackInventoryPlus.LOGGER.info(
                    "[FlashbackInventory+] captured book page: {}", currentPage);
            out.add(new FieldEntry("screen.__bookPage", FieldEntry.INT, String.valueOf(currentPage)));
        } catch (Throwable ignored) {
            // a book screen we cannot introspect falls back to the empty book on replay
        }
    }

    /**
     * The recipe book panel's open/closed state lives in {@code ClientRecipeBook.isOpen(type)}, which
     * the replay viewer does not inherit. Capture the screen's own {@code visible} flag so the replay
     * can reopen the panel exactly as recorded.
     */
    private static void captureRecipeBook(Screen screen, List<FieldEntry> out) {
        try {
            Class<?> bookType = net.minecraft.client.gui.screens.recipebook.RecipeBookComponent.class;
            for (Class<?> c = screen.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                    if (!bookType.isAssignableFrom(f.getType())) {
                        continue;
                    }
                    f.setAccessible(true);
                    Object book = f.get(screen);
                    if (book == null) {
                        continue;
                    }
                    Boolean open = readBooleanField(book, "field_33679");
                    if (open != null) {
                        out.add(new FieldEntry("screen.__recipeBookOpen", FieldEntry.BOOL, Boolean.toString(open)));
                    }
                }
            }
        } catch (Throwable ignored) {
            // non-recipe-book screens simply skip this capture
        }
    }

    private static Boolean readBooleanField(Object owner, String intermediaryName) {
        try {
            for (Class<?> c = owner.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                    if (f.getType() != boolean.class || java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
                        continue;
                    }
                    if (f.getName().equals(intermediaryName)) {
                        f.setAccessible(true);
                        return f.getBoolean(owner);
                    }
                }
            }
        } catch (Throwable ignored) {
            // fall through to null
        }
        return null;
    }

    private static void captureStonecutter(net.minecraft.world.inventory.AbstractContainerMenu menu,
                                           List<SlotData> slots, List<FieldEntry> out) {
        if (!(menu instanceof net.minecraft.world.inventory.StonecutterMenu sc)) {
            return;
        }
        try {
            var access = Minecraft.getInstance().level.registryAccess();
            int i = 0;
            int total = sc.getRecipes().size();
            for (var holder : sc.getRecipes()) {
                ItemStack result = holder.value().getResultItem(access);
                if (result.isEmpty()) {
                    continue;
                }
                slots.add(new SlotData(1000 + i, 0, 0, result.copy()));
                i++;
            }
            com.flashbackinventoryplus.FlashbackInventoryPlus.LOGGER.info(
                    "[FlashbackInventory+] stonecutter capture: {} recipes, {} recorded", total, i);
            out.add(new FieldEntry("menu.__stonecutIndex", FieldEntry.INT,
                    String.valueOf(sc.getSelectedRecipeIndex())));
        } catch (Throwable ignored) {
            // a stonecutter whose recipes cannot be read keeps the recomputed list on replay
        }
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

    /**
     * Ships the 60 Hz shoulder camera samples collected since the previous tick. Empty unless the
     * shoulder perspective was active, so every other recording stays exactly as it was.
     */
    private void flushCamera() {
        double[] trace = CameraSampler.drain();
        if (trace == null) {
            return;
        }
        try {
            sink.camera(trace);
        } catch (Throwable t) {
            if (PlusConfig.get().debugLog) {
                com.flashbackinventoryplus.FlashbackInventoryPlus.LOGGER.warn("camera trace write failed", t);
            }
        }
    }

    /** Ships the 50 Hz cursor samples collected since the previous tick (one action per tick). */
    private void flushCursor() {
        float[] trace = MouseSampler.drain();
        if (trace == null) {
            return;
        }
        try {
            sink.mouse(trace);
        } catch (Throwable t) {
            if (PlusConfig.get().debugLog) {
                com.flashbackinventoryplus.FlashbackInventoryPlus.LOGGER.warn("cursor trace write failed", t);
            }
        }
    }

    private void recordPlayer(LocalPlayer player) {
        PlayerState state = PlayerCapture.capture(player);
        int hash = PlayerCapture.hash(state);
        if (!playerHashValid || hash != lastPlayerHash) {
            playerHashValid = true;
            lastPlayerHash = hash;
            sink.player(state);
        }
    }

    /**
     * Records the death moment once: the message the game would have printed and the hardcore flag.
     * The replay rebuilds a real {@code DeathScreen} from this, instead of guessing from health.
     */
    private void recordDeath(LocalPlayer player) {
        if (deathRecorded || !player.isDeadOrDying()) {
            return;
        }
        deathRecorded = true;
        String message;
        try {
            message = player.getCombatTracker().getDeathMessage().getString();
        } catch (Throwable t) {
            message = net.minecraft.network.chat.Component
                    .translatable("death.attack.generic", player.getDisplayName()).getString();
        }
        boolean hardcore = false;
        try {
            Minecraft minecraft = Minecraft.getInstance();
            hardcore = minecraft.level != null && minecraft.level.getLevelData().isHardcore();
        } catch (Throwable ignored) {
            // a level without level data is not hardcore
        }
        sink.death(new DeathInfo(message, hardcore));
    }

    /**
     * The {@code /title} overlay, written whenever it changes - which, while a title is on screen,
     * means once per tick (the countdown moves every tick). That is the point: the replay then
     * reproduces the fade exactly, and seeking to any tick shows the right amount of fade.
     */
    private void recordTitle() {
        com.flashbackinventoryplus.data.TitleData data = TitleCapture.capture();
        if (!titleValid || !data.equals(lastTitle)) {
            titleValid = true;
            lastTitle = data;
            sink.title(data);
        }
    }

    /**
     * Everything the HUD draws above the hotbar outside of {@code /title}: the action-bar line and the
     * recent-chat block. Written on change only, so a quiet tick costs nothing; the action-bar
     * countdown makes that once per tick while a line is up, which is what reproduces its fade.
     */
    private void recordHudText() {
        com.flashbackinventoryplus.data.HudTextData data = HudTextCapture.capture();
        if (!hudTextValid || !data.equals(lastHudText)) {
            hudTextValid = true;
            lastHudText = data;
            sink.hudText(data);
        }
    }

    void recordKeys() {        if (!PlusConfig.get().recordKeys) {
            return;
        }
        List<String> keys = InputCapture.keysDown();
        if (!keys.equals(lastKeys)) {
            lastKeys = keys;
            sink.keys(new KeySnapshot(keys, System.currentTimeMillis()));
        }
    }
}
