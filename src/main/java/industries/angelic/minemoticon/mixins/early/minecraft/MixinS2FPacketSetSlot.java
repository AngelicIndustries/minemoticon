package industries.angelic.minemoticon.mixins.early.minecraft;

import net.minecraft.item.ItemStack;
import net.minecraft.network.Packet;
import net.minecraft.network.play.server.S2FPacketSetSlot;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import industries.angelic.minemoticon.server.PlainText;

@Mixin(S2FPacketSetSlot.class)
public abstract class MixinS2FPacketSetSlot implements PlainText.Source {

    @Shadow
    private int field_149179_a;

    @Shadow
    private int field_149177_b;

    @Shadow
    private ItemStack field_149178_c;

    @Override
    public Packet minemoticon$withoutEmojis() {
        ItemStack shown = PlainText.of(field_149178_c);
        return shown == field_149178_c ? (Packet) (Object) this
            : new S2FPacketSetSlot(field_149179_a, field_149177_b, shown);
    }
}
