package industries.angelic.minemoticon.api;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

import net.minecraft.client.Minecraft;
import net.minecraft.util.ResourceLocation;

import industries.angelic.minemoticon.Minemoticon;

// Emoji received from another player or server. Texture loaded from local cache file.
public class EmojiFromRemote extends Emoji implements RenderableEmoji {

    private final File cacheFile;
    private final String checksum;
    private final boolean usable; // if true, appears in picker
    private final String hoverText;
    private SharedTexture shared;

    public EmojiFromRemote(String name, String checksum, File cacheFile, String category, boolean usable) {
        this(name, checksum, cacheFile, category, usable, "");
    }

    public EmojiFromRemote(String name, String checksum, File cacheFile, String category, boolean usable,
        String hoverText) {
        this.name = name;
        this.checksum = checksum;
        this.cacheFile = cacheFile;
        this.category = category;
        this.usable = usable;
        this.hoverText = hoverText != null ? hoverText : "";
        this.strings.add(":" + name + ":");
    }

    // The texture manager keeps one texture per location, so emojis with the same image have to use the
    // same one: a second would replace the first after it started loading.
    private static final class SharedTexture {

        final ResourceLocation location;
        final FileTexture texture;
        int users;

        SharedTexture(String checksum, File file) {
            location = new ResourceLocation(Minemoticon.MODID, "textures/remote/" + checksum);
            texture = new FileTexture(file);
            Minecraft.getMinecraft()
                .getTextureManager()
                .loadTexture(location, texture);
        }
    }

    private static final Map<String, SharedTexture> TEXTURES = new HashMap<>();

    private void checkLoad() {
        if (shared != null) return;
        shared = TEXTURES.computeIfAbsent(checksum, ignored -> new SharedTexture(checksum, cacheFile));
        shared.users++;
    }

    @Override
    public ResourceLocation getResourceLocation() {
        checkLoad();
        return shared.location;
    }

    @Override
    public float[] getUV() {
        checkLoad();
        return shared.texture.getCurrentUV();
    }

    @Override
    public boolean isLoaded() {
        return shared != null && shared.texture.isUploaded();
    }

    public String getChecksum() {
        return checksum;
    }

    public boolean isUsable() {
        return usable;
    }

    public String getHoverText() {
        return hoverText;
    }

    // Drawing it again loads it again
    public void destroy() {
        if (shared == null) return;
        if (--shared.users == 0) {
            TEXTURES.remove(checksum);
            Minecraft.getMinecraft()
                .getTextureManager()
                .deleteTexture(shared.location);
        }
        shared = null;
    }
}
