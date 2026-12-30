package industries.angelic.minemoticon.mixins.early.minecraft;

import net.minecraft.network.Packet;
import net.minecraft.network.play.server.S2DPacketOpenWindow;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import industries.angelic.minemoticon.server.PlainText;

@Mixin(S2DPacketOpenWindow.class)
public abstract class MixinS2DPacketOpenWindow implements PlainText.Source {

    @Shadow
    private int field_148909_a;

    @Shadow
    private int field_148907_b;

    @Shadow
    private String field_148908_c;

    @Shadow
    private int field_148905_d;

    @Shadow
    private boolean field_148906_e;

    @Shadow
    private int field_148904_f;

    @Override
    public Packet minemoticon$withoutEmojis() {
        return new S2DPacketOpenWindow(
            field_148909_a,
            field_148907_b,
            PlainText.of(field_148908_c),
            field_148905_d,
            field_148906_e,
            field_148904_f);
    }
}
