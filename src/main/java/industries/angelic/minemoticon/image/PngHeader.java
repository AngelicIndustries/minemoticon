package industries.angelic.minemoticon.image;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

// Reads what a PNG claims to be without decoding it. A few KB of PNG can unpack to gigabytes, so the
// size has to be known before ImageIO sees the data.
final class PngHeader {

    private static final int[] SIGNATURE = { 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A };
    private static final int FIRST_CHUNK = SIGNATURE.length;
    // Length and type before the data, CRC after it
    private static final int CHUNK_OVERHEAD = 12;
    private static final Set<String> IMAGE_CHUNKS = new HashSet<>(
        Arrays.asList("IHDR", "PLTE", "tRNS", "IDAT", "IEND", "sRGB", "gAMA", "cHRM", "pHYs", "sBIT", "bKGD"));

    final int width;
    final int height;

    private PngHeader(int width, int height) {
        this.width = width;
        this.height = height;
    }

    static boolean isPng(byte[] data) {
        if (data == null || data.length < SIGNATURE.length) {
            return false;
        }
        for (int i = 0; i < SIGNATURE.length; i++) {
            if ((data[i] & 0xFF) != SIGNATURE[i]) {
                return false;
            }
        }
        return true;
    }

    static PngHeader read(byte[] data) throws IOException {
        if (!isPng(data) || data.length < FIRST_CHUNK + CHUNK_OVERHEAD + 13
            || !"IHDR".equals(chunkType(data, FIRST_CHUNK))) {
            throw new IOException("Not a PNG image");
        }
        int width = readInt(data, FIRST_CHUNK + 8);
        int height = readInt(data, FIRST_CHUNK + 12);
        if (width <= 0 || height <= 0) {
            throw new IOException("PNG has invalid dimensions");
        }
        return new PngHeader(width, height);
    }

    // Only image data: no text, profiles or other payloads, and nothing after the end
    static void requireClean(byte[] data) throws IOException {
        read(data);
        int offset = FIRST_CHUNK;
        while (offset + CHUNK_OVERHEAD <= data.length) {
            int length = readInt(data, offset);
            String type = chunkType(data, offset);
            if (length < 0 || length > data.length - offset - CHUNK_OVERHEAD) {
                throw new IOException("PNG is cut off");
            }
            if (!IMAGE_CHUNKS.contains(type)) {
                throw new IOException("PNG has extra data");
            }
            offset += CHUNK_OVERHEAD + length;
            if ("IEND".equals(type)) {
                if (offset != data.length) {
                    throw new IOException("PNG has extra data");
                }
                return;
            }
        }
        throw new IOException("PNG is cut off");
    }

    private static String chunkType(byte[] data, int offset) {
        return new String(data, offset + 4, 4, StandardCharsets.ISO_8859_1);
    }

    private static int readInt(byte[] data, int offset) {
        return (data[offset] & 0xFF) << 24 | (data[offset + 1] & 0xFF) << 16
            | (data[offset + 2] & 0xFF) << 8
            | data[offset + 3] & 0xFF;
    }
}
