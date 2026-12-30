package industries.angelic.minemoticon.api;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.atomic.AtomicReference;

import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.ResourceLocation;

import org.apache.commons.io.IOUtils;

import industries.angelic.minemoticon.Minemoticon;
import industries.angelic.minemoticon.image.EmojiImageData;
import industries.angelic.minemoticon.image.EmojiImageLoader;
import industries.angelic.minemoticon.render.EmojiTextureUtil;

public class ResourceTexture extends AbstractTexture implements EmojiTexture {

    private final ResourceLocation sourceLocation;
    private final AtomicReference<EmojiImageData> pendingImage = new AtomicReference<>();
    private volatile boolean uploaded;
    private volatile boolean failed;
    private volatile EmojiImageData imageData;

    public ResourceTexture(ResourceLocation sourceLocation) {
        this.sourceLocation = sourceLocation;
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
                IResource resource = resourceManager.getResource(sourceLocation);
                if (resource == null) {
                    failed = true;
                    return;
                }
                try (InputStream stream = resource.getInputStream()) {
                    byte[] bytes = IOUtils.toByteArray(stream);
                    pendingImage.set(EmojiImageLoader.read(bytes, sourceLocation.getResourcePath()));
                }
            } catch (Exception e) {
                failed = true;
                Minemoticon.LOG.error("Failed to load resource emoji from {}", sourceLocation, e);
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
