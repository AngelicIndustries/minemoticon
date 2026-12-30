package industries.angelic.minemoticon.mixins.early.minecraft;

import net.minecraft.network.Packet;
import net.minecraft.network.play.server.S02PacketChat;
import net.minecraft.util.IChatComponent;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import industries.angelic.minemoticon.server.PlainText;

@Mixin(S02PacketChat.class)
public abstract class MixinS02PacketChat implements PlainText.Source {

    @Shadow
    private IChatComponent field_148919_a;

    @Shadow
    private boolean field_148918_b;

    @Override
    public Packet minemoticon$withoutEmojis() {
        IChatComponent shown = PlainText.of(field_148919_a);
        return shown == field_148919_a ? (Packet) (Object) this : new S02PacketChat(shown, field_148918_b);
    }
}
