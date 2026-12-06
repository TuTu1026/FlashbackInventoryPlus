package com.flashbackinventoryplus.compat;

import com.flashbackinventoryplus.FlashbackInventoryPlus;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.function.Consumer;

/**
 * Reflection front door to Flashback.
 * <p>
 * Flashback's 1.21.1 jar is published intermediary-mapped, so it cannot be put on the compile
 * classpath of a Loom project without remapping it (which Loom refuses because the jar was built
 * with a newer Loom). Everything we need is five stable, non-obfuscated member names, so we talk to
 * it reflectively instead: no 210 MB compile dependency, no mapping conflicts, and the very same
 * behaviour at runtime.
 * <p>
 * All calls degrade to no-ops when Flashback is absent, so the mod still loads on its own.
 */
public final class FlashbackBridge {

    /** Receives one custom action payload straight from the replay reader. */
    public interface ActionHandler {
        void handle(Object replayServer, RegistryFriendlyByteBuf buf);
    }

    /** Writes one custom action into the .flashback file. */
    public interface WriterTask {
        void write(Object writer, RegistryFriendlyByteBuf buf);
    }

    private static final String FLASHBACK_CLASS = "com.moulberry.flashback.Flashback";
    private static final String ACTION_INTERFACE = "com.moulberry.flashback.action.Action";
    private static final String ACTION_REGISTRY = "com.moulberry.flashback.action.ActionRegistry";
    private static final String REPLAY_WRITER = "com.moulberry.flashback.io.ReplayWriter";
    private static final String RECORDER_CLASS = "com.moulberry.flashback.record.Recorder";
    private static final String REPLAY_SERVER = "com.moulberry.flashback.playback.ReplayServer";

    private static boolean available;
    private static Throwable failure;
    private static volatile boolean warnedMissingAction;
    private static volatile boolean loggedFirstWrite;

    private static Class<?> actionInterface;
    private static Field recorderField;
    private static Method isInReplayMethod;
    private static Method getReplayServerMethod;
    private static Method registerMethod;
    private static Method readyToWriteMethod;
    private static Method isPausedMethod;
    private static Method submitCustomTaskMethod;
    private static Method startActionMethod;
    private static Method finishActionMethod;
    private static Method friendlyByteBufMethod;
    private static Method replayTickMethod;
    private static Method isExportingMethod;
    private static Method getSpectatingPlayerMethod;

    static {
        try {
            Class<?> flashback = Class.forName(FLASHBACK_CLASS);
            actionInterface = Class.forName(ACTION_INTERFACE);
            Class<?> registry = Class.forName(ACTION_REGISTRY);
            Class<?> writer = Class.forName(REPLAY_WRITER);
            Class<?> recorder = Class.forName(RECORDER_CLASS);
            Class<?> server = Class.forName(REPLAY_SERVER);

            recorderField = flashback.getField("RECORDER");
            isInReplayMethod = flashback.getMethod("isInReplay");
            getReplayServerMethod = flashback.getMethod("getReplayServer");
            registerMethod = registry.getMethod("register", actionInterface);
            readyToWriteMethod = recorder.getMethod("readyToWrite");
            isPausedMethod = recorder.getMethod("isPaused");
            submitCustomTaskMethod = recorder.getMethod("submitCustomTask", Consumer.class);
            startActionMethod = writer.getMethod("startAction", actionInterface);
            finishActionMethod = writer.getMethod("finishAction", actionInterface);
            friendlyByteBufMethod = writer.getMethod("friendlyByteBuf");
            replayTickMethod = server.getMethod("getReplayTick");
            isExportingMethod = flashback.getMethod("isExporting");
            try {
                getSpectatingPlayerMethod = flashback.getMethod("getSpectatingPlayer");
            } catch (Throwable ignored) {
                getSpectatingPlayerMethod = null;
            }
            available = true;
        } catch (Throwable t) {
            failure = t;
            available = false;
        }
    }

    private FlashbackBridge() {
    }

    public static boolean available() {
        if (!available && failure != null) {
            FlashbackInventoryPlus.LOGGER.warn("[FlashbackInventory+] Flashback API not reachable: {}", failure.toString());
            failure = null;
        }
        return available;
    }

    // ------------------------------------------------------------------ replay side

    public static boolean isInReplay() {
        if (!available) {
            return false;
        }
        try {
            return (Boolean) isInReplayMethod.invoke(null);
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * The player entity Flashback currently has the camera riding, or {@code null} before one is
     * spectated. Mirrors the upstream hand-renderer's own notion of "spectating".
     */
    public static Object spectatingPlayer() {
        if (!available || getSpectatingPlayerMethod == null) {
            return null;
        }
        try {
            return getSpectatingPlayerMethod.invoke(null);
        } catch (Throwable t) {
            return null;
        }
    }

    /** The live {@code ReplayServer}, or {@code null} outside a replay. */
    public static Object replayServer() {
        if (!available) {
            return null;
        }
        try {
            return getReplayServerMethod.invoke(null);
        } catch (Throwable t) {
            return null;
        }
    }

    public static int replayTick(Object replayServer) {
        if (!available || replayServer == null) {
            return -1;
        }
        try {
            return (Integer) replayTickMethod.invoke(replayServer);
        } catch (Throwable t) {
            return -1;
        }
    }

    /** Current replay tick, or {@code -1} when not replaying. */
    public static int replayTick() {
        return replayTick(replayServer());
    }

    /**
     * True while Flashback is rendering video out of a replay ({@code Flashback.EXPORT_JOB} exists
     * and is running). Used to keep the GUI replay on during an export and to stop pretending we own
     * the keyboard then - ESC must reach Flashback so its "hold 3 s to cancel" still works.
     */
    public static boolean isExporting() {
        if (!available) {
            return false;
        }
        try {
            return (Boolean) isExportingMethod.invoke(null);
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Flips {@code ReplayServer.replayPaused}. Backs the {@code P} key while the takeover is active:
     * the editor no longer receives key events, so play/pause has to be forwarded by us.
     *
     * @return the new paused state, or {@code null} when not in a replay
     */
    public static Boolean togglePause() {
        Object server = replayServer();
        if (!available || server == null) {
            return null;
        }
        try {
            Field paused = server.getClass().getField("replayPaused");
            boolean now = !paused.getBoolean(server);
            paused.setBoolean(server, now);
            return now;
        } catch (Throwable t) {
            return null;
        }
    }

    // ------------------------------------------------------------------ record side

    public static Object recorder() {
        if (!available) {
            return null;
        }
        try {
            return recorderField.get(null);
        } catch (Throwable t) {
            return null;
        }
    }

    public static boolean readyToWrite(Object recorder) {
        if (!available || recorder == null) {
            return false;
        }
        try {
            return (Boolean) readyToWriteMethod.invoke(recorder);
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean isPaused(Object recorder) {
        if (!available || recorder == null) {
            return true;
        }
        try {
            return (Boolean) isPausedMethod.invoke(recorder);
        } catch (Throwable t) {
            return true;
        }
    }

    /**
     * Registers a custom action and returns the object Flashback expects back when writing it.
     * Returns {@code null} when Flashback is unavailable.
     */
    public static Object registerAction(ResourceLocation name, ActionHandler handler) {
        if (!available) {
            return null;
        }
        try {
            InvocationHandler invocation = (proxy, method, args) -> {
                switch (method.getName()) {
                    case "name":
                        return name;
                    case "handle": {
                        RegistryFriendlyByteBuf buf = args != null && args.length > 1
                                ? (RegistryFriendlyByteBuf) args[1] : null;
                        if (buf != null) {
                            handler.handle(args[0], buf);
                        }
                        return null;
                    }
                    case "hashCode":
                        return System.identityHashCode(proxy);
                    case "equals":
                        return proxy == (args == null ? null : args[0]);
                    case "toString":
                        return "flashbackinventoryplus:" + name.getPath();
                    default:
                        return null;
                }
            };
            // Flashback's ActionRegistry rejects a second action of the same class, and
            // ReplayWriter looks actions up by *identity*. A java.lang.reflect.Proxy reuses one
            // generated class per (loader, interfaces) pair, so giving every action its own tiny
            // class loader is what makes four distinct, individually registered actions possible.
            ClassLoader isolatedLoader = new ClassLoader(actionInterface.getClassLoader()) {
            };
            Object action = Proxy.newProxyInstance(isolatedLoader,
                    new Class<?>[]{actionInterface}, invocation);
            registerMethod.invoke(null, action);
            return action;
        } catch (Throwable t) {
            FlashbackInventoryPlus.LOGGER.warn("[FlashbackInventory+] could not register action {}", name, t);
            return null;
        }
    }

    /** Runs {@code task} inside Flashback's custom-task queue for the given action. */
    public static void submit(Object action, WriterTask task) {
        if (!available) {
            return;
        }
        if (action == null) {
            if (!warnedMissingAction) {
                warnedMissingAction = true;
                FlashbackInventoryPlus.LOGGER.warn(
                        "[FlashbackInventory+] not writing GUI actions: Flashback action registration failed");
            }
            return;
        }
        Object recorder = recorder();
        if (recorder == null || !readyToWrite(recorder) || isPaused(recorder)) {
            return;
        }
        try {
            Consumer<Object> consumer = writer -> {
                try {
                    startActionMethod.invoke(writer, action);
                    RegistryFriendlyByteBuf buf = (RegistryFriendlyByteBuf) friendlyByteBufMethod.invoke(writer);
                    task.write(writer, buf);
                    finishActionMethod.invoke(writer, action);
                    if (!loggedFirstWrite) {
                        loggedFirstWrite = true;
                        FlashbackInventoryPlus.LOGGER.info(
                                "[FlashbackInventory+] first custom action written to the replay");
                    }
                } catch (Throwable t) {
                    FlashbackInventoryPlus.LOGGER.warn("[FlashbackInventory+] action write failed", t);
                }
            };
            submitCustomTaskMethod.invoke(recorder, consumer);
        } catch (Throwable t) {
            FlashbackInventoryPlus.LOGGER.warn("[FlashbackInventory+] custom task submit failed", t);
        }
    }
}
