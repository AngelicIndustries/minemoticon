package industries.angelic.minemoticon.mixins.early.minecraft;

import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.Packet;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import industries.angelic.minemoticon.server.PlainText;

@Mixin(NetHandlerPlayServer.class)
public abstract class MixinNetHandlerPlayServer {

    @Shadow
    @Final
    public NetworkManager netManager;

    @ModifyVariable(method = "sendPacket", at = @At("HEAD"), argsOnly = true)
    private Packet minemoticon$writeOutEmojis(Packet packet) {
        return packet instanceof PlainText.Source && PlainText.isNeededFor(netManager) ? PlainText.convert(packet)
            : packet;
    }

    // Goes straight to the connection
    @ModifyVariable(method = "kickPlayerFromServer", at = @At("HEAD"), argsOnly = true)
    private String minemoticon$writeOutKickReason(String reason) {
        return PlainText.isNeededFor(netManager) ? PlainText.of(reason) : reason;
    }
}
