package industries.angelic.minemoticon.network;

import java.util.List;

import cpw.mods.fml.common.network.ByteBufUtils;
import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import industries.angelic.minemoticon.text.EmojiPua;
import io.netty.buffer.ByteBuf;

// Server -> Client: these stored emojis were deleted. 1.0.0 servers send no references, and 1.0.0
// clients ignore them and forget every remote emoji.
public class PacketRemoteEmoteClear implements IMessage {

    public String puas;

    public PacketRemoteEmoteClear() {
        this("");
    }

    public PacketRemoteEmoteClear(String puas) {
        this.puas = puas;
    }

    @Override
    public void fromBytes(ByteBuf buf) {
        puas = buf.isReadable() ? ByteBufUtils.readUTF8String(buf) : "";
    }

    @Override
    public void toBytes(ByteBuf buf) {
        ByteBufUtils.writeUTF8String(buf, puas);
    }

    public static class Handler implements IMessageHandler<PacketRemoteEmoteClear, IMessage> {

        @Override
        public IMessage onMessage(PacketRemoteEmoteClear message, MessageContext ctx) {
            List<String> removed = EmojiPua.decodeLeasePayload(message.puas);
            if (removed.isEmpty()) {
                EmoteClientHandler.clearRemoteEmojis();
            } else {
                EmoteClientHandler.onEmojisDeleted(removed);
            }
            return null;
        }
    }
}
