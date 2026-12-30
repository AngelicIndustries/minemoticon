package industries.angelic.minemoticon.image;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Locale;

import javax.imageio.ImageIO;

import industries.angelic.angellib.util.GifUtil;
import industries.angelic.angellib.util.ImageUtil;
import industries.angelic.angellib.util.QoiUtil;
import industries.angelic.angellib.util.WebpUtil;

public final class EmojiImageLoader {

    public static final String STATIC_FILE_EXTENSION = ".png";

    static final int MAX_ATLAS_SIDE = 4096;
    // All frames of an animation sent between players, 256 frames at 128x128. Every client that sees it
    // holds this many pixels however small the file is.
    private static final int MAX_TRANSFER_ANIMATION_PIXELS = 2048 * 2048;

    private EmojiImageLoader() {}

    public static final class SanitizedEmojiData {

        private final byte[] bytes;
        private final String fileExtension;

        public SanitizedEmojiData(byte[] bytes, String fileExtension) {
            this.bytes = bytes;
            this.fileExtension = fileExtension;
        }

        public byte[] getBytes() {
            return bytes;
        }

        public String getFileExtension() {
            return fileExtension;
        }
    }

    public static EmojiImageData read(File file) throws IOException {
        return read(Files.readAllBytes(file.toPath()), file.getName());
    }

    public static EmojiImageData read(byte[] rawBytes, String sourceName) throws IOException {
        if (EmojiAnimationCodec.isEncoded(rawBytes)) {
            return EmojiAnimationCodec.decode(rawBytes);
        }

        if (looksLikeGif(rawBytes, sourceName)) {
            return readGif(rawBytes);
        }

        if (looksLikeAnimatedWebp(rawBytes, sourceName)) {
            return readAnimatedWebp(rawBytes);
        }

        BufferedImage image = decodeStaticImage(rawBytes, sourceName);
        if (image == null) {
            throw new IOException("Unsupported emoji image format");
        }
        return EmojiImageData.fromStatic(image);
    }

    public static SanitizedEmojiData sanitizeForTransfer(byte[] rawBytes, String sourceName,
        boolean enforceMaxDimension, int maxDimension) throws IOException {
        if (EmojiAnimationCodec.isEncoded(rawBytes)) {
            EmojiImageData imageData = EmojiAnimationCodec.decode(rawBytes);
            validateDimensions(imageData, enforceMaxDimension, maxDimension);
            validateAtlasSize(imageData);
            validateAnimationPixels(imageData, enforceMaxDimension);
            return new SanitizedEmojiData(rawBytes, EmojiAnimationCodec.FILE_EXTENSION);
        }

        if (looksLikeGif(rawBytes, sourceName)) {
            EmojiImageData imageData = readGif(rawBytes);
            validateDimensions(imageData, enforceMaxDimension, maxDimension);
            validateAtlasSize(imageData);
            validateAnimationPixels(imageData, enforceMaxDimension);

            if (imageData.isAnimated()) {
                return new SanitizedEmojiData(
                    EmojiAnimationCodec.encode(imageData),
                    EmojiAnimationCodec.FILE_EXTENSION);
            }

            return new SanitizedEmojiData(encodeCleanPng(imageData.getAtlasImage()), STATIC_FILE_EXTENSION);
        }

        if (looksLikeAnimatedWebp(rawBytes, sourceName)) {
            EmojiImageData imageData = readAnimatedWebp(rawBytes);
            validateDimensions(imageData, enforceMaxDimension, maxDimension);
            validateAtlasSize(imageData);
            validateAnimationPixels(imageData, enforceMaxDimension);

            if (imageData.isAnimated()) {
                return new SanitizedEmojiData(
                    EmojiAnimationCodec.encode(imageData),
                    EmojiAnimationCodec.FILE_EXTENSION);
            }

            return new SanitizedEmojiData(encodeCleanPng(imageData.getAtlasImage()), STATIC_FILE_EXTENSION);
        }

        BufferedImage image = decodeStaticImage(rawBytes, sourceName);
        if (image == null) {
            throw new IOException("Unsupported emoji image format");
        }

        EmojiImageData imageData = EmojiImageData.fromStatic(image);
        validateDimensions(imageData, enforceMaxDimension, maxDimension);
        return new SanitizedEmojiData(encodeCleanPng(imageData.getAtlasImage()), STATIC_FILE_EXTENSION);
    }

    // Checks a payload another client made with sanitizeForTransfer. It's kept byte for byte: PNG encoders
    // differ between Java builds, so encoding it again would change its checksum.
    public static void validateTransfer(byte[] payload, int maxDimension) throws IOException {
        EmojiImageData imageData;
        if (EmojiAnimationCodec.isEncoded(payload)) {
            imageData = EmojiAnimationCodec.decode(payload);
            if (!imageData.isAnimated()) {
                throw new IOException("Animated emoji has only one frame");
            }
        } else {
            PngHeader header = PngHeader.read(payload);
            if (header.width > maxDimension || header.height > maxDimension) {
                throw new IOException(
                    "Emoji dimensions " + header.width + "x" + header.height + " exceed max " + maxDimension);
            }
            PngHeader.requireClean(payload);
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(payload));
            if (image == null) {
                throw new IOException("Unsupported emoji image format");
            }
            imageData = EmojiImageData.fromStatic(image);
        }
        validateDimensions(imageData, true, maxDimension);
        validateAnimationPixels(imageData, true);
    }

    // Whether a downloaded payload is a format and size this client will load
    public static void validateDownload(byte[] payload) throws IOException {
        if (EmojiAnimationCodec.isEncoded(payload)) {
            return; // decode() checks before unpacking
        }
        PngHeader header = PngHeader.read(payload);
        if (header.width > MAX_ATLAS_SIDE || header.height > MAX_ATLAS_SIDE) {
            throw new IOException("Emoji dimensions " + header.width + "x" + header.height + " are too large");
        }
    }

    public static File findCachedFile(File directory, String checksum) {
        if (directory == null || !directory.isDirectory() || !isSafeChecksum(checksum)) {
            return null;
        }

        File encoded = new File(directory, checksum + EmojiAnimationCodec.FILE_EXTENSION);
        if (encoded.isFile()) {
            return encoded;
        }

        File png = new File(directory, checksum + STATIC_FILE_EXTENSION);
        if (png.isFile()) {
            return png;
        }

        File[] matches = directory.listFiles(
            file -> file.isFile() && file.getName()
                .startsWith(checksum + "."));
        if (matches == null || matches.length == 0) {
            return null;
        }
        return matches[0];
    }

    public static String fileExtensionForPayload(byte[] rawBytes) {
        return EmojiAnimationCodec.isEncoded(rawBytes) ? EmojiAnimationCodec.FILE_EXTENSION : STATIC_FILE_EXTENSION;
    }

    private static EmojiImageData readGif(byte[] gifBytes) throws IOException {
        GifUtil.GifData gif = GifUtil.readGif(gifBytes);
        return readAnimatedImage(gif, "GIF");
    }

    private static EmojiImageData readAnimatedWebp(byte[] webpBytes) throws IOException {
        GifUtil.GifData webp = WebpUtil.readAnimated(webpBytes);
        return readAnimatedImage(webp, "WebP");
    }

    private static EmojiImageData readAnimatedImage(GifUtil.GifData animation, String formatName) throws IOException {
        int frameCount = animation.getFrameCount();
        if (frameCount <= 0) {
            throw new IOException(formatName + " has no frames");
        }

        if (frameCount == 1) {
            return EmojiImageData.fromStatic(animation.getFrame(0));
        }

        int frameWidth = 0;
        int frameHeight = 0;
        BufferedImage[] frames = new BufferedImage[frameCount];
        int[] delaysMs = new int[frameCount];

        for (int i = 0; i < frameCount; i++) {
            BufferedImage frame = ImageUtil.copyToArgb(animation.getFrame(i));
            frames[i] = frame;
            frameWidth = Math.max(frameWidth, frame.getWidth());
            frameHeight = Math.max(frameHeight, frame.getHeight());
            delaysMs[i] = animation.getDelayMs(i);
        }

        if (frameWidth <= 0 || frameHeight <= 0) {
            throw new IOException(formatName + " has invalid frame dimensions");
        }

        int framesPerRow = Math.max(1, Math.min(frameCount, MAX_ATLAS_SIDE / frameWidth));
        int rowCount = (frameCount + framesPerRow - 1) / framesPerRow;
        long atlasWidth = (long) framesPerRow * frameWidth;
        long atlasHeight = (long) rowCount * frameHeight;
        if (atlasWidth > MAX_ATLAS_SIDE || atlasHeight > MAX_ATLAS_SIDE) {
            throw new IOException("Animated emoji atlas would exceed " + MAX_ATLAS_SIDE + "px");
        }

        BufferedImage atlas = new BufferedImage((int) atlasWidth, (int) atlasHeight, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = atlas.createGraphics();
        for (int i = 0; i < frameCount; i++) {
            int col = i % framesPerRow;
            int row = i / framesPerRow;
            graphics.drawImage(frames[i], col * frameWidth, row * frameHeight, null);
        }
        graphics.dispose();

        return EmojiImageData.fromAnimation(atlas, frameWidth, frameHeight, frameCount, framesPerRow, delaysMs);
    }

    private static BufferedImage decodeStaticImage(byte[] rawBytes, String sourceName) throws IOException {
        String lowerName = sourceName == null ? "" : sourceName.toLowerCase(Locale.ROOT);

        if (looksLikeQoi(rawBytes, lowerName)) {
            return QoiUtil.readImage(rawBytes);
        }

        if (looksLikeWebp(rawBytes, lowerName)) {
            return WebpUtil.readImage(rawBytes);
        }

        return ImageIO.read(new ByteArrayInputStream(rawBytes));
    }

    private static void validateDimensions(EmojiImageData imageData, boolean enforceMaxDimension, int maxDimension)
        throws IOException {
        if (imageData.getFrameWidth() <= 0 || imageData.getFrameHeight() <= 0) {
            throw new IOException("Emoji has invalid dimensions");
        }
        if (imageData.getFrameWidth() > MAX_ATLAS_SIDE || imageData.getFrameHeight() > MAX_ATLAS_SIDE) {
            throw new IOException(
                "Emoji dimensions " + imageData
                    .getFrameWidth() + "x" + imageData.getFrameHeight() + " exceed safe max " + MAX_ATLAS_SIDE);
        }
        if (enforceMaxDimension
            && (imageData.getFrameWidth() > maxDimension || imageData.getFrameHeight() > maxDimension)) {
            throw new IOException(
                "Emoji dimensions " + imageData
                    .getFrameWidth() + "x" + imageData.getFrameHeight() + " exceed max " + maxDimension);
        }
    }

    private static void validateAtlasSize(EmojiImageData imageData) throws IOException {
        if (imageData.getAtlasImage()
            .getWidth() > MAX_ATLAS_SIDE
            || imageData.getAtlasImage()
                .getHeight() > MAX_ATLAS_SIDE) {
            throw new IOException("Animated emoji atlas exceeds " + MAX_ATLAS_SIDE + "px");
        }
    }

    private static void validateAnimationPixels(EmojiImageData imageData, boolean enforce) throws IOException {
        if (!enforce || !imageData.isAnimated()) {
            return;
        }
        long pixels = (long) imageData.getAtlasImage()
            .getWidth() * imageData.getAtlasImage()
                .getHeight();
        if (pixels > MAX_TRANSFER_ANIMATION_PIXELS) {
            throw new IOException(
                "Animation is too large (" + imageData.getFrameCount()
                    + " frames of "
                    + imageData.getFrameWidth()
                    + "x"
                    + imageData.getFrameHeight()
                    + ")");
        }
    }

    private static byte[] encodeCleanPng(BufferedImage image) throws IOException {
        BufferedImage clean = ImageUtil.copyToArgb(image);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        if (!ImageIO.write(clean, "png", output)) {
            throw new IOException("Failed to encode PNG");
        }
        return output.toByteArray();
    }

    private static boolean looksLikeGif(byte[] rawBytes, String sourceName) {
        return hasMagic(rawBytes, "GIF87a") || hasMagic(rawBytes, "GIF89a")
            || sourceName != null && sourceName.toLowerCase(Locale.ROOT)
                .endsWith(".gif");
    }

    private static boolean looksLikeQoi(byte[] rawBytes, String sourceName) {
        return hasMagic(rawBytes, "qoif") || sourceName.endsWith(".qoi");
    }

    private static boolean looksLikeWebp(byte[] rawBytes, String sourceName) {
        if (sourceName.endsWith(".webp")) {
            return true;
        }
        return rawBytes != null && rawBytes.length >= 12
            && rawBytes[0] == 'R'
            && rawBytes[1] == 'I'
            && rawBytes[2] == 'F'
            && rawBytes[3] == 'F'
            && rawBytes[8] == 'W'
            && rawBytes[9] == 'E'
            && rawBytes[10] == 'B'
            && rawBytes[11] == 'P';
    }

    private static boolean looksLikeAnimatedWebp(byte[] rawBytes, String sourceName) {
        return looksLikeWebp(rawBytes, sourceName) && WebpUtil.isAnimated(rawBytes);
    }

    private static boolean hasMagic(byte[] rawBytes, String magic) {
        if (rawBytes == null || rawBytes.length < magic.length()) {
            return false;
        }
        for (int i = 0; i < magic.length(); i++) {
            if (rawBytes[i] != (byte) magic.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isSafeChecksum(String checksum) {
        if (checksum == null || checksum.length() != 40) {
            return false;
        }
        for (int i = 0; i < checksum.length(); i++) {
            char c = checksum.charAt(i);
            if (!(c >= '0' && c <= '9' || c >= 'a' && c <= 'f' || c >= 'A' && c <= 'F')) {
                return false;
            }
        }
        return true;
    }
}
