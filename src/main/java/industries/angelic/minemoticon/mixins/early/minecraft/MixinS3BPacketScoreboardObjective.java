package industries.angelic.minemoticon.mixins.early.minecraft;

import net.minecraft.network.Packet;
import net.minecraft.network.play.server.S3BPacketScoreboardObjective;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import industries.angelic.minemoticon.server.PlainText;

@Mixin(S3BPacketScoreboardObjective.class)
public abstract class MixinS3BPacketScoreboardObjective implements PlainText.Source {

    @Shadow
    private String field_149343_a;

    @Shadow
    private String field_149341_b;

    @Shadow
    private int field_149342_c;

    // Only the title: the other name is the key that later packets use
    @Override
    public Packet minemoticon$withoutEmojis() {
        MixinS3BPacketScoreboardObjective copy = (MixinS3BPacketScoreboardObjective) (Object) new S3BPacketScoreboardObjective();
        copy.field_149343_a = field_149343_a;
        copy.field_149341_b = PlainText.of(field_149341_b);
        copy.field_149342_c = field_149342_c;
        return (Packet) (Object) copy;
    }
}
