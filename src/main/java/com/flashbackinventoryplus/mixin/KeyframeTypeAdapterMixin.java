package com.flashbackinventoryplus.mixin;

import com.flashbackinventoryplus.keyframe.PerspectiveKeyframe;
import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonSerializationContext;
import com.moulberry.flashback.keyframe.Keyframe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.lang.reflect.Type;

/**
 * Teaches Flashback's keyframe JSON adapter about the FIP {@code perspective} keyframe.
 *
 * <p>Flashback serialises keyframes with a hard-coded {@code typeSwitch} over its own classes and an
 * equally hard-coded switch on the {@code "type"} string when reading; anything else falls into the
 * adapter's default branch, which throws. Registering a {@code KeyframeType} is therefore not enough
 * to make a custom track survive "save project": without this mixin the save would fail the moment a
 * Perspective node exists.</p>
 *
 * <p>Both directions are intercepted at HEAD and answered only for our own type; every vanilla
 * keyframe keeps going through Flashback's original code untouched.</p>
 */
@Mixin(targets = "com.moulberry.flashback.keyframe.Keyframe$TypeAdapter", remap = false)
public class KeyframeTypeAdapterMixin {

    private static final String PERSPECTIVE_TYPE = "perspective";
    private static final String FIELD_TYPE = "type";
    private static final String FIELD_PERSPECTIVE = "perspective";

    @Inject(method = "serialize", at = @At("HEAD"), cancellable = true, remap = false)
    private void flashbackinventoryplus$serializePerspective(Keyframe keyframe, Type type,
                                                             JsonSerializationContext context,
                                                             CallbackInfoReturnable<JsonElement> cir) {
        if (!(keyframe instanceof PerspectiveKeyframe perspective)) {
            return;
        }
        JsonObject json = new JsonObject();
        json.addProperty(FIELD_TYPE, PERSPECTIVE_TYPE);
        json.addProperty(FIELD_PERSPECTIVE, perspective.perspective);
        cir.setReturnValue(json);
    }

    @Inject(method = "deserialize", at = @At("HEAD"), cancellable = true, remap = false)
    private void flashbackinventoryplus$deserializePerspective(JsonElement element, Type type,
                                                              JsonDeserializationContext context,
                                                              CallbackInfoReturnable<Keyframe> cir) {
        if (element == null || !element.isJsonObject()) {
            return;
        }
        JsonObject json = element.getAsJsonObject();
        boolean tagged = json.has(FIELD_TYPE) && PERSPECTIVE_TYPE.equals(json.get(FIELD_TYPE).getAsString());
        // Legacy repair: projects written before the "type" field existed carry
        // {"perspective":n,"interpolationType":"..."} in the undo history, and loading them used to
        // throw "Unable to determine type of keyframe" - which dropped every track in the scene. Any
        // object that carries a "perspective" number and no known type is one of ours.
        boolean untagged = !json.has(FIELD_TYPE) && json.has(FIELD_PERSPECTIVE);
        if (!tagged && !untagged) {
            return;
        }
        int value = 2;
        try {
            if (json.has(FIELD_PERSPECTIVE)) {
                value = json.get(FIELD_PERSPECTIVE).getAsInt();
            }
        } catch (RuntimeException e) {
            throw new JsonParseException("Invalid perspective keyframe value", e);
        }
        cir.setReturnValue(new PerspectiveKeyframe(value));
    }
}