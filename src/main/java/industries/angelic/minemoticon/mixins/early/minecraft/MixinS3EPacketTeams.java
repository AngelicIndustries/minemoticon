package industries.angelic.minemoticon.mixins.early.minecraft;

import java.util.Collection;

import net.minecraft.network.Packet;
import net.minecraft.network.play.server.S3EPacketTeams;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import industries.angelic.minemoticon.server.PlainText;

@Mixin(S3EPacketTeams.class)
public abstract class MixinS3EPacketTeams implements PlainText.Source {

    @Shadow
    private String field_149320_a;

    @Shadow
    private String field_149318_b;

    @Shadow
    private String field_149319_c;

    @Shadow
    private String field_149316_d;

    @Shadow
    private Collection<String> field_149317_e;

    @Shadow
    private int field_149314_f;

    @Shadow
    private int field_149315_g;

    // The team's key and its members stay as they are
    @Override
    public Packet minemoticon$withoutEmojis() {
        MixinS3EPacketTeams copy = (MixinS3EPacketTeams) (Object) new S3EPacketTeams();
        copy.field_149320_a = field_149320_a;
        copy.field_149318_b = PlainText.of(field_149318_b);
        copy.field_149319_c = PlainText.of(field_149319_c);
        copy.field_149316_d = PlainText.of(field_149316_d);
        copy.field_149317_e = field_149317_e;
        copy.field_149314_f = field_149314_f;
        copy.field_149315_g = field_149315_g;
        return (Packet) (Object) copy;
    }
}
