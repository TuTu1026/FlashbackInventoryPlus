package com.flashbackinventoryplus.mixin;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * Field-level access to vanilla's {@code /title} state.
 *
 * <p>Mixtures of reasons:</p>
 * <ul>
 *   <li>Recording has to read the exact same fields vanilla draws from (title, subtitle, the three
 *       timing values and the countdown), so the replay reproduces the original frame instead of
 *       recomputing an approximation.</li>
 *   <li>Replay has to write those fields back and then call vanilla's own private
 *       {@code renderTitle}, which is what makes the replayed title pixel-identical - alpha ramp,
 *       4x main title, 2x subtitle, the dark backdrop box and the clipping-free centring all come
 *       from Mojang, not from us.</li>
 * </ul>
 *
 * <p>Accessors are resolved against the mapping table at build time, so they keep working in
 * production where the fields are {@code field_xxxx}.</p>
 */
@Mixin(Gui.class)
public interface GuiTitleAccessor {

    @Accessor("title")
    Component flashbackinventoryplus$getTitle();

    @Accessor("title")
    void flashbackinventoryplus$setTitle(Component title);

    @Accessor("subtitle")
    Component flashbackinventoryplus$getSubtitle();

    @Accessor("subtitle")
    void flashbackinventoryplus$setSubtitle(Component subtitle);

    @Accessor("titleTime")
    int flashbackinventoryplus$getTitleTime();

    @Accessor("titleTime")
    void flashbackinventoryplus$setTitleTime(int ticks);

    @Accessor("titleFadeInTime")
    int flashbackinventoryplus$getTitleFadeInTime();

    @Accessor("titleFadeInTime")
    void flashbackinventoryplus$setTitleFadeInTime(int ticks);

    @Accessor("titleStayTime")
    int flashbackinventoryplus$getTitleStayTime();

    @Accessor("titleStayTime")
    void flashbackinventoryplus$setTitleStayTime(int ticks);

    @Accessor("titleFadeOutTime")
    int flashbackinventoryplus$getTitleFadeOutTime();

    @Accessor("titleFadeOutTime")
    void flashbackinventoryplus$setTitleFadeOutTime(int ticks);

    /** Vanilla's own title drawing: {@code Gui.renderTitle}. */
    @Invoker("renderTitle")
    void flashbackinventoryplus$renderTitle(GuiGraphics graphics, DeltaTracker deltaTracker);
}
