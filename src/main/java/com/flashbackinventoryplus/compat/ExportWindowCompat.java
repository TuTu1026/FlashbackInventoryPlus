package com.flashbackinventoryplus.compat;

import com.flashbackinventoryplus.FlashbackInventoryPlus;
import com.flashbackinventoryplus.config.PlusConfig;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;

/**
 * The two FIP checkboxes inside Flashback's export window.
 *
 * <p>Flashback's export UI is not a vanilla {@code Screen} - it is an ImGui window
 * ({@code com.moulberry.flashback.editor.ui.windows.StartExportWindow}), and the ImGui fork it
 * bundles is shaded as {@code imgui.moulberry90}. So the widgets cannot be
 * {@code net.minecraft.client.gui.components.Checkbox}; they have to be drawn with ImGui itself, and
 * every call into that library goes through reflection because it is not a compile dependency.</p>
 *
 * <p>Only the {@code checkbox(String, ImBoolean)} overload may be used. The other overload,
 * {@code checkbox(String, boolean)}, marshals the value across JNI as a plain {@code boolean} instead
 * of a persistent {@code boolean[]}: the native side reads it, flips its own temporary copy and the
 * Java side throws that copy away, so the return value only reports the clicked frame and falls back
 * to {@code false} on every other frame. Driving a config write from that return value makes the
 * checkbox light up for a single frame and then clear itself - the exact symptom this class fixes.
 * The {@code ImBoolean} overload hands the native side {@code ImBoolean.getData()}, i.e. the real
 * backing array, so the state survives between frames.</p>
 *
 * <p>Nothing here is allowed to break an export: any reflection failure disables the widgets for the
 * rest of the session and leaves the config values at their defaults.</p>
 */
public final class ExportWindowCompat {

    /** English on purpose - Flashback's own UI and the ASCII-only source rule. */
    private static final String LABEL_GUI = "GUI replay (FIP)";
    private static final String LABEL_PERSPECTIVE = "Perspective keyframes (FIP)";

    /** One persistent ImBoolean per label - sharing a single box between two widgets desyncs them. */
    private static final Map<String, Object> BOXES = new HashMap<>();

    private static Method checkboxWithBox;
    private static Method imBooleanGet;
    private static Method imBooleanSet;
    private static Constructor<?> imBooleanCtor;

    private static boolean lookupDone;
    private static boolean loggedFailure;

    private ExportWindowCompat() {
    }

    /**
     * Draws both checkboxes and writes changes straight back to the config.
     *
     * <p>Called once per frame from the export window, right after Flashback has drawn its own video
     * options, so the widgets land inside the same window and pick up its theme.</p>
     */
    public static void drawToggle() {
        PlusConfig config = PlusConfig.get();
        Boolean gui = drawCheckbox(LABEL_GUI, config.exportGuiReplay);
        if (gui != null && gui != config.exportGuiReplay) {
            config.exportGuiReplay = gui;
            config.save();
            FlashbackInventoryPlus.LOGGER.info(
                    "[FlashbackInventory+] export option: GUI replay {}", gui ? "ON" : "OFF");
        }
        Boolean perspective = drawCheckbox(LABEL_PERSPECTIVE, config.perspectiveKeyframes);
        if (perspective != null && perspective != config.perspectiveKeyframes) {
            config.perspectiveKeyframes = perspective;
            config.save();
            FlashbackInventoryPlus.LOGGER.info(
                    "[FlashbackInventory+] export option: Perspective keyframes {}",
                    perspective ? "ON" : "OFF");
        }
    }

    /**
     * One ImGui checkbox.
     *
     * @return the state the widget carries after this frame, or {@code null} when it cannot be drawn
     */
    private static Boolean drawCheckbox(String label, boolean current) {
        try {
            if (!lookupDone) {
                lookup();
            }
            if (checkboxWithBox == null) {
                return null;
            }
            Object box = BOXES.get(label);
            if (box == null) {
                box = imBooleanCtor.getParameterCount() == 1
                        ? imBooleanCtor.newInstance(current)
                        : imBooleanCtor.newInstance();
                BOXES.put(label, box);
            }
            // Feed the config value in first: ImGui combines "what the caller wants" with its own
            // click handling for this frame, so a click still wins, but the widget never shows a
            // stale state on the frames in between.
            imBooleanSet.invoke(box, current);
            checkboxWithBox.invoke(null, label, box);
            Object value = imBooleanGet.invoke(box);
            return value instanceof Boolean b ? b : null;
        } catch (Throwable t) {
            if (!loggedFailure) {
                loggedFailure = true;
                FlashbackInventoryPlus.LOGGER.warn(
                        "[FlashbackInventory+] export window: could not draw the FIP toggles", t);
            }
            return null;
        }
    }

    /** Resolves the persistent-checkbox overload. Called once. */
    private static void lookup() {
        lookupDone = true;
        try {
            Class<?> imgui = Class.forName("imgui.moulberry90.ImGui");
            Class<?> imBooleanClass = Class.forName("imgui.moulberry90.type.ImBoolean");
            checkboxWithBox = imgui.getMethod("checkbox", String.class, imBooleanClass);
            imBooleanGet = imBooleanClass.getMethod("get");
            imBooleanSet = imBooleanClass.getMethod("set", boolean.class);
            try {
                imBooleanCtor = imBooleanClass.getConstructor(boolean.class);
            } catch (NoSuchMethodException e) {
                imBooleanCtor = imBooleanClass.getConstructor();
            }
        } catch (Throwable t) {
            checkboxWithBox = null;
            loggedFailure = true;
            FlashbackInventoryPlus.LOGGER.warn(
                    "[FlashbackInventoryPlus+] export window: ImGui checkbox unavailable, "
                            + "the FIP toggles stay at their config values", t);
        }
    }
}