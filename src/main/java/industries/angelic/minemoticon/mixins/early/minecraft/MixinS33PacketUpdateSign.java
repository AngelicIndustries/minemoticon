package industries.angelic.minemoticon.mixins.early.minecraft;

import net.minecraft.network.Packet;
import net.minecraft.network.play.server.S33PacketUpdateSign;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import industries.angelic.minemoticon.server.PlainText;

@Mixin(S33PacketUpdateSign.class)
public abstract class MixinS33PacketUpdateSign implements PlainText.Source {

    @Shadow
    private int field_149352_a;

    @Shadow
    private int field_149350_b;

    @Shadow
    private int field_149351_c;

    @Shadow
    private String[] field_149349_d;

    @Override
    public Packet minemoticon$withoutEmojis() {
        String[] lines = new String[field_149349_d.length];
        for (int i = 0; i < lines.length; i++) {
            lines[i] = PlainText.of(field_149349_d[i]);
        }
        return new S33PacketUpdateSign(field_149352_a, field_149350_b, field_149351_c, lines);
    }
}
