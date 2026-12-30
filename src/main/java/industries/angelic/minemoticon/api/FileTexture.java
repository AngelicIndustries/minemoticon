package industries.angelic.minemoticon.api;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicReference;

import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.resources.IResourceManager;

import industries.angelic.minemoticon.Minemoticon;
import industries.angelic.minemoticon.image.EmojiImageData;
import industries.angelic.minemoticon.image.EmojiImageLoader;
import industries.angelic.minemoticon.render.EmojiTextureUtil;

// Loads an emoji image from a local file and uploads to GL lazily.
public class FileTexture extends AbstractTexture implements EmojiTexture {

    private final File imageFile;
    private final AtomicReference<EmojiImageData> pendingImage = new AtomicReference<>();
    private volatile boolean uploaded;
    private volatile boolean failed;
    private volatile EmojiImageData imageData;

    public FileTexture(File imageFile) {
        this.imageFile = imageFile;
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
    public void loadTexture(IResourceManager resourceManager) throws IOException {
        DownloadedTexture.submitToPool(() -> {
            try {
                pendingImage.set(EmojiImageLoader.read(imageFile));
            } catch (Exception | OutOfMemoryError e) {
                failed = true;
                Minemoticon.LOG.error("Failed to read pack emoji from {}", imageFile.getName(), e);
            }
        });
    }

    @Override
    public int getGlTextureId() {
        int id = super.getGlTextureId();
        EmojiImageData newImageData = pendingImage.getAndSet(null);
        if (newImageData != null) {
            BufferedImage atlasImage = newImageData.getAtlasImage();
            EmojiTextureUtil.uploadFilteredTexture(id, atlasImage);
            newImageData.releaseAtlasImage();
            imageData = newImageData;
            uploaded = true;
        }
        return id;
    }

    public float[] getCurrentUV() {
        EmojiImageData currentImageData = imageData;
        if (currentImageData == null || !currentImageData.isAnimated()) {
            return null;
        }
        return currentImageData.getUvForTime(System.currentTimeMillis());
    }
}
