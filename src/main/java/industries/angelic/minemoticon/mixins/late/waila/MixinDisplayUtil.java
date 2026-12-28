package industries.angelic.minemoticon.mixins.late.waila;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

import industries.angelic.minemoticon.EmojiConfig;
import industries.angelic.minemoticon.render.EmojiRenderer;

@Pseudo
@Mixin(targets = "mcp.mobius.waila.overlay.DisplayUtil", remap = false)
public abstract class MixinDisplayUtil {

    @WrapMethod(method = "getDisplayWidth", require = 0)
    private static int minemoticon$measureTooltip(String text, Operation<Integer> original) {
        return minemoticon$withWailaIcons(original, text);
    }

    @WrapMethod(method = "drawString", require = 0)
    private static void minemoticon$drawTooltip(String text, int x, int y, int color, boolean shadow,
        Operation<Void> original) {
        minemoticon$withWailaIcons(original, text, x, y, color, shadow);
    }

    @Unique
    private static <T> T minemoticon$withWailaIcons(Operation<T> original, Object... args) {
        if (!EmojiConfig.preserveWailaIcons) return original.call(args);
        boolean previous = EmojiRenderer.setWailaIcons(true);
        try {
            return original.call(args);
        } finally {
            EmojiRenderer.setWailaIcons(previous);
        }
    }
}
