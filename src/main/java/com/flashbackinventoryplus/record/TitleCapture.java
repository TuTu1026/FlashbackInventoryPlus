package com.flashbackinventoryplus.record;

import com.flashbackinventoryplus.data.TitleData;
import com.flashbackinventoryplus.mixin.GuiTitleAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/**
 * Reads vanilla's {@code /title} state straight out of {@code Gui}.
 *
 * <p>Deliberately not a packet hook: {@code Gui} already holds the resolved result of
 * {@code SetTitleTextPacket} / {@code SetSubtitleTextPacket} / {@code SetTitlesAnimationPacket} /
 * {@code ClearTitlesPacket} (clamped times, countdown, null after it expired), so sampling the fields
 * per tick reproduces exactly what the screen showed - including weird server timings and a title
 * that was cleared early.</p>
 */
public final class TitleCapture {

    private TitleCapture() {
    }

    public static TitleData capture() {
        try {
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft.gui == null) {
                return TitleData.EMPTY;
            }
            GuiTitleAccessor access = (GuiTitleAccessor) (Object) minecraft.gui;
            Component title = access.flashbackinventoryplus$getTitle();
            int remaining = access.flashbackinventoryplus$getTitleTime();
            // Vanilla draws nothing without a main title, or once the countdown reached zero.
            if (title == null || remaining <= 0) {
                return TitleData.EMPTY;
            }
            Component subtitle = access.flashbackinventoryplus$getSubtitle();
            return new TitleData(
                    title.getString(),
                    subtitle == null ? "" : subtitle.getString(),
                    access.flashbackinventoryplus$getTitleFadeInTime(),
                    access.flashbackinventoryplus$getTitleStayTime(),
                    access.flashbackinventoryplus$getTitleFadeOutTime(),
                    remaining);
        } catch (Throwable t) {
            return TitleData.EMPTY;
        }
    }
}
