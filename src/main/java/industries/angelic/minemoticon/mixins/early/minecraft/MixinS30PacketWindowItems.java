package industries.angelic.minemoticon.mixins.early.minecraft;

import java.util.Arrays;

import net.minecraft.item.ItemStack;
import net.minecraft.network.Packet;
import net.minecraft.network.play.server.S30PacketWindowItems;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import industries.angelic.minemoticon.server.PlainText;

@Mixin(S30PacketWindowItems.class)
public abstract class MixinS30PacketWindowItems implements PlainText.Source {

    @Shadow
    private int field_148914_a;

    @Shadow
    private ItemStack[] field_148913_b;

    @Override
    public Packet minemoticon$withoutEmojis() {
        ItemStack[] shown = new ItemStack[field_148913_b.length];
        boolean changed = false;
        for (int i = 0; i < shown.length; i++) {
            shown[i] = PlainText.of(field_148913_b[i]);
            changed |= shown[i] != field_148913_b[i];
        }
        return changed ? new S30PacketWindowItems(field_148914_a, Arrays.asList(shown)) : (Packet) (Object) this;
    }
}
