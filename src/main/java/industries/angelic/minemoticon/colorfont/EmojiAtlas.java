package industries.angelic.minemoticon.colorfont;

import java.awt.image.BufferedImage;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.TextureUtil;
import net.minecraft.client.resources.IResourceManager;

import industries.angelic.minemoticon.api.EmojiTexture;

// Holds a single atlas texture with UV lookup for all glyphs.
// Shared by all EmojiFromAtlas instances for a given font.
public class EmojiAtlas {

    private final Map<String, float[]> uvLookup = new HashMap<>(); // unified -> [u0, v0, u1, v1]
    private final AtlasTexture texture = new AtlasTexture();
    private volatile boolean ready;

    public boolean isReady() {
        return ready;
    }

    public float[] getUV(String unified) {
        return uvLookup.get(unified);
    }

    public void setUVs(Map<String, float[]> uvs) {
        uvLookup.putAll(uvs);
    }

    public void setImage(BufferedImage image) {
        texture.setPendingImage(image);
        ready = true;
    }

    // The texture still gets registered, so its emojis can be drawn as failed
    public void setFailed() {
        texture.failed = true;
        ready = true;
    }

    public AtlasTexture getTexture() {
        return texture;
    }

    public boolean hasGlyph(String unified) {
        return uvLookup.containsKey(unified);
    }

    // GL texture that uploads the atlas image lazily
    public static class AtlasTexture extends AbstractTexture implements EmojiTexture {

        // AtlasBuilder calls us from its worker. Convert the PNG here, before the first render.
        private static final class Pixels {

            final int width;
            final int height;
            final int[] argb;

            Pixels(BufferedImage image) {
                width = image.getWidth();
                height = image.getHeight();
                argb = image.getRGB(0, 0, width, height, null, 0, width);
            }
        }

        private final AtomicReference<Pixels> pendingImage = new AtomicReference<>();
        private volatile boolean uploaded;
        private volatile boolean failed;

        void setPendingImage(BufferedImage img) {
            pendingImage.set(new Pixels(img));
        }

        @Override
        public boolean isUploaded() {
            return uploaded;
        }

        @Override
        public boolean isFailed() {
            return failed;
        }

        @Override
        public void loadTexture(IResourceManager resourceManager) {
            // No-op; image is set externally via setPendingImage
        }

        @Override
        public int getGlTextureId() {
            int id = super.getGlTextureId();
            Pixels img = pendingImage.getAndSet(null);
            if (img != null) {
                // allocateTexture binds id. Upload level zero with the same linear filter and repeat wrap.
                TextureUtil.allocateTexture(id, img.width, img.height);
                TextureUtil.uploadTextureMipmap(new int[][] { img.argb }, img.width, img.height, 0, 0, true, false);
                uploaded = true;
            }
            return id;
        }
    }
}
