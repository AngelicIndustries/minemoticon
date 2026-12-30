package industries.angelic.minemoticon.mixins.early.forge;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import cpw.mods.fml.common.network.handshake.FMLHandshakeMessage;
import cpw.mods.fml.common.network.handshake.NetworkDispatcher;
import industries.angelic.minemoticon.Minemoticon;
import industries.angelic.minemoticon.server.PlainText;
import io.netty.channel.ChannelHandlerContext;

// The HELLO state, which gets the client's mod list. Forge doesn't keep it.
@Mixin(targets = "cpw.mods.fml.common.network.handshake.FMLHandshakeServerState$2", remap = false)
public abstract class MixinFMLHandshakeServerState {

    @Inject(
        method = "accept(Lio/netty/channel/ChannelHandlerContext;Lcpw/mods/fml/common/network/handshake/FMLHandshakeMessage;)Lcpw/mods/fml/common/network/handshake/FMLHandshakeServerState;",
        at = @At("HEAD"),
        remap = false)
    private void minemoticon$rememberMod(ChannelHandlerContext ctx, FMLHandshakeMessage message,
        CallbackInfoReturnable<?> cir) {
        if (message instanceof FMLHandshakeMessage.ModList list && list.modList()
            .containsKey(Minemoticon.MODID)) {
            PlainText.onClientHasMod(
                ctx.channel()
                    .attr(NetworkDispatcher.FML_DISPATCHER)
                    .get().manager);
        }
    }
}
