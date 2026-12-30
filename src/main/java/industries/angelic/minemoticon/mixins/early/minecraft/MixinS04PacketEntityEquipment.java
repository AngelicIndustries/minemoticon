package industries.angelic.minemoticon.mixins.early.minecraft;

import net.minecraft.item.ItemStack;
import net.minecraft.network.Packet;
import net.minecraft.network.play.server.S04PacketEntityEquipment;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import industries.angelic.minemoticon.server.PlainText;

@Mixin(S04PacketEntityEquipment.class)
public abstract class MixinS04PacketEntityEquipment implements PlainText.Source {

    @Shadow
    private int field_149394_a;

    @Shadow
    private int field_149392_b;

    @Shadow
    private ItemStack field_149393_c;

    @Override
    public Packet minemoticon$withoutEmojis() {
        ItemStack shown = PlainText.of(field_149393_c);
        return shown == field_149393_c ? (Packet) (Object) this
            : new S04PacketEntityEquipment(field_149394_a, field_149392_b, shown);
    }
}
