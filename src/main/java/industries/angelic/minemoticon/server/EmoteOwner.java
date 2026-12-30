package industries.angelic.minemoticon.server;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;

// Who stored emojis belong to. The key is the account, so a renamed player keeps them. The name is the
// one they last joined with, for display and commands.
public final class EmoteOwner {

    public final String key;
    public final String name;

    EmoteOwner(String key, String name) {
        this.key = key;
        this.name = name != null ? name : "";
    }

    public static EmoteOwner of(EntityPlayerMP player) {
        return new EmoteOwner(
            player.getUniqueID()
                .toString(),
            player.getCommandSenderName());
    }

    // The player whose own world this is. Limits are there for everyone else, LAN guests included.
    public boolean isHost() {
        MinecraftServer server = MinecraftServer.getServer();
        return server != null && server.isSinglePlayer() && name.equals(server.getServerOwner());
    }
}
