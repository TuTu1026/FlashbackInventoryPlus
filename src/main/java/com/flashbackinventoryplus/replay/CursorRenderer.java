package com.flashbackinventoryplus.replay;

import com.flashbackinventoryplus.FlashbackInventoryPlus;
import com.flashbackinventoryplus.config.PlusConfig;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Draws the recorded mouse pointer using the host's own cursor bitmap (.cur/.ani), decoded at
 * runtime and uploaded as a dynamic texture. The sprite is offset by its hotspot so that the tip
 * lands exactly on the recorded point (the point used for hover hit-testing).
 */
public final class CursorRenderer {

    private static final ResourceLocation TEXTURE_ID =
            ResourceLocation.fromNamespaceAndPath(FlashbackInventoryPlus.MOD_ID, "replay_cursor");

    private static boolean attempted;
    private static int width;
    private static int height;
    private static int hotspotX;
    private static int hotspotY;

    private CursorRenderer() {
    }

    /** Size of the drawn pointer in GUI pixels: a normal OS cursors is 32px, i.e. 16 GUI pixels. */
    private static final int CURSOR_GUI_SIZE = 16;

    public static void draw(GuiGraphics graphics, int guiX, int guiY) {
        graphics.pose().pushPose();
        try {
            // Vanilla draws item stacks and tooltips with a positive z offset (container slots sit
            // at z = 100) and GUI rendering honours that depth, so a plain draw at z = 0 ends up
            // *under* the icons it is meant to sit above. Push the pointer past every layer.
            graphics.pose().translate(0.0f, 0.0f, 1000.0f);
            drawAt(graphics, guiX, guiY);
        } finally {
            graphics.pose().popPose();
        }
    }

    private static void drawAt(GuiGraphics graphics, int guiX, int guiY) {
        if (!PlusConfig.get().systemCursor) {
            if (PlusConfig.get().drawFallbackCursor) {
                drawFallback(graphics, guiX, guiY);
            }
            return;
        }
        ensureLoaded();
        if (width <= 0) {
            if (PlusConfig.get().drawFallbackCursor) {
                drawFallback(graphics, guiX, guiY);
            }
            return;
        }
        // The .cur payload is often a 128x128 (or larger) master image; drawing it at native size
        // produces a giant arrow. Normalise to a cursor-sized sprite and scale the hotspot with it.
        double k = (double) CURSOR_GUI_SIZE / Math.max(width, height);
        int drawW = (int) Math.max(1, Math.round(width * k));
        int drawH = (int) Math.max(1, Math.round(height * k));
        int offX = (int) Math.round(hotspotX * k);
        int offY = (int) Math.round(hotspotY * k);
        graphics.blit(TEXTURE_ID, guiX - offX, guiY - offY, 0.0f, 0.0f, drawW, drawH, drawW, drawH);
    }

    private static void drawFallback(GuiGraphics graphics, int x, int y) {
        // a small, sharp arrow: vertical stem + two wings, 3px hit box at (x, y)
        int white = 0xFFFFFFFF;
        int black = 0xFF000000;
        for (int i = 0; i < 10; i++) {
            int len = 1 + i / 2;
            graphics.fill(x + i / 2, y + i, x + i / 2 + len, y + i + 1, i % 2 == 0 ? black : white);
        }
        graphics.fill(x, y, x + 3, y + 3, 0x33000000);
    }

    private static synchronized void ensureLoaded() {
        if (attempted) {
            return;
        }
        attempted = true;
        Path candidate = findCursorFile();
        if (candidate == null) {
            FlashbackInventoryPlus.LOGGER.info("[FlashbackInventory+] no system cursor file found, using fallback");
            return;
        }
        try {
            byte[] bytes = Files.readAllBytes(candidate);
            load(bytes);
            FlashbackInventoryPlus.LOGGER.info("[FlashbackInventory+] cursor {} ({}x{}, hotspot {}, {})",
                    candidate.getFileName(), width, height, hotspotX, hotspotY);
        } catch (Throwable t) {
            FlashbackInventoryPlus.LOGGER.warn("[FlashbackInventory+] cursor decode failed for {}", candidate, t);
        }
    }

    private static Path findCursorFile() {
        String configured = System.getProperty("flashbackinventoryplus.cursor");
        if (configured != null) {
            Path p = Path.of(configured);
            if (Files.isRegularFile(p)) {
                return p;
            }
        }
        String win = System.getenv("SystemRoot");
        if (win == null) {
            return null;
        }
        Path cursors = Path.of(win, "Cursors");
        String[] names = {"aero_arrow.cur", "Windows Arrow.cur", "arrow.cur", "aero_arrow_xl.cur", "default.cur"};
        for (String name : names) {
            Path p = cursors.resolve(name);
            if (Files.isRegularFile(p)) {
                return p;
            }
        }
        return null;
    }

    private static void load(byte[] bytes) throws Exception {
        ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        int reserved = buffer.getShort();
        int type = buffer.getShort();
        int count = buffer.getShort();
        if (reserved != 0 || type != 2 || count <= 0) {
            return;
        }
        int bestOffset = -1;
        int bestSize = -1;
        int bestW = 0;
        int bestH = 0;
        int bestHotX = 0;
        int bestHotY = 0;
        for (int i = 0; i < count; i++) {
            int w = buffer.get() & 0xFF;
            int h = buffer.get() & 0xFF;
            buffer.get();
            buffer.get();
            int hotX = buffer.getShort() & 0xFFFF;
            int hotY = buffer.getShort() & 0xFFFF;
            int size = buffer.getInt();
            int offset = buffer.getInt();
            if (size > bestSize) {
                bestSize = size;
                bestOffset = offset;
                bestW = w == 0 ? 256 : w;
                bestH = h == 0 ? 256 : h;
                bestHotX = hotX;
                bestHotY = hotY;
            }
        }
        if (bestOffset < 0) {
            return;
        }
        byte[] data = new byte[bestSize];
        System.arraycopy(bytes, bestOffset, data, 0, Math.min(bestSize, bytes.length - bestOffset));

        NativeImage image;
        if (data.length > 8 && data[0] == (byte) 0x89 && data[1] == 'P') {
            image = fromPng(data);
        } else {
            image = fromDib(data, bestW, bestH);
        }
        if (image == null) {
            return;
        }
        width = image.getWidth();
        height = image.getHeight();
        hotspotX = bestHotX;
        hotspotY = bestHotY;
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.getTextureManager().register(TEXTURE_ID, new DynamicTexture(image));
    }

    private static NativeImage fromPng(byte[] data) {
        try {
            BufferedImage buffered = ImageIO.read(new ByteArrayInputStream(data));
            if (buffered == null) {
                return null;
            }
            NativeImage image = new NativeImage(NativeImage.Format.RGBA, buffered.getWidth(), buffered.getHeight(), false);
            for (int y = 0; y < buffered.getHeight(); y++) {
                for (int x = 0; x < buffered.getWidth(); x++) {
                    int argb = buffered.getRGB(x, y);
                    image.setPixelRGBA(x, y, argb);
                }
            }
            return image;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Decodes a 32bpp bottom-up DIB payload (the usual .cur body). */
    private static NativeImage fromDib(byte[] data, int declaredW, int declaredH) {
        try {
            ByteBuffer buffer = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
            int headerSize = buffer.getInt();
            int w = buffer.getInt();
            int h2 = buffer.getInt();
            buffer.getShort();
            int bitCount = buffer.getShort();
            int compression = buffer.getInt();
            if (headerSize < 40 || compression != 0) {
                return null;
            }
            int h = Math.abs(h2) / 2;
            if (bitCount != 32) {
                // 24/8-bit cursors are rare; decoding them wrongly would be worse than the fallback.
                return null;
            }
            NativeImage image = new NativeImage(NativeImage.Format.RGBA, w, h, false);
            int pixelOffset = headerSize;
            int bytesPerRow = w * 4;
            for (int y = 0; y < h; y++) {
                int srcRow = (h - 1 - y) * bytesPerRow + pixelOffset;
                for (int x = 0; x < w; x++) {
                    int idx = srcRow + x * 4;
                    if (idx + 3 >= data.length) {
                        continue;
                    }
                    int b = data[idx] & 0xFF;
                    int g = data[idx + 1] & 0xFF;
                    int r = data[idx + 2] & 0xFF;
                    int a = data[idx + 3] & 0xFF;
                    // fully transparent pixels often carry a stale alpha of 0 but black RGB
                    int argb = (a << 24) | (r << 16) | (g << 8) | b;
                    image.setPixelRGBA(x, y, argb);
                }
            }
            return image;
        } catch (Throwable t) {
            return null;
        }
    }
}
