package industries.angelic.minemoticon.image;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.fail;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.Random;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

import javax.imageio.ImageIO;

import org.junit.Test;

public class EmojiTransferTest {

    private static final int MAX = 128;

    @Test
    public void acceptsWhatClientsSend() throws IOException {
        byte[] payload = EmojiImageLoader.sanitizeForTransfer(png(64, 48), "a.png", true, MAX)
            .getBytes();
        EmojiImageLoader.validateTransfer(payload, MAX);
        EmojiImageLoader.validateTransfer(animation(16, 32, 32, 8, 256, 64), MAX);
    }

    // Another Java build compresses the same image differently
    @Test
    public void acceptsOtherEncoders() throws IOException {
        for (int level : new int[] { Deflater.NO_COMPRESSION, Deflater.BEST_SPEED, Deflater.BEST_COMPRESSION }) {
            EmojiImageLoader.validateTransfer(rawPng(32, 32, 32, 32, level), MAX);
        }
    }

    @Test
    public void rejectsBadPayloads() throws IOException {
        byte[] good = rawPng(32, 32, 32, 32, 6);
        assertRejected("trailing data", concat(good, new byte[] { 1 }));
        assertRejected("cut off", Arrays.copyOf(good, good.length - 5));
        assertRejected("text chunk", withChunk(good, "tEXt", "Comment\0hello".getBytes("ISO-8859-1")));
        assertRejected("too wide", rawPng(129, 8, 129, 8, 6));
        assertRejected("bomb", rawPng(60000, 60000, 1, 1, 6));
        assertRejected("jpeg", jpeg());
        assertRejected("empty", new byte[0]);
        assertRejected("too many frames", animation(1024, 128, 128, 32, 4096, 4096));
        assertRejected("atlas larger than its frames", animation(2, 32, 32, 2, 4096, 4096));
        assertRejected("single frame", animation(1, 32, 32, 1, 32, 32));
        assertRejected("animation with trailing data", concat(animation(2, 8, 8, 2, 16, 8), new byte[4]));
    }

    // Broken input may only fail the way callers expect
    @Test
    public void survivesGarbage() throws IOException {
        Random random = new Random(11);
        byte[][] seeds = { rawPng(16, 16, 16, 16, 6), animation(4, 16, 16, 2, 32, 32) };
        for (int round = 0; round < 6000; round++) {
            byte[] data = seeds[round % 2].clone();
            for (int i = random.nextInt(6); i >= 0; i--) {
                data[random.nextInt(data.length)] = (byte) random.nextInt(256);
            }
            if (random.nextInt(4) == 0) {
                data = Arrays.copyOf(data, random.nextInt(data.length));
            }
            try {
                EmojiImageLoader.validateTransfer(data, MAX);
            } catch (Exception expected) {
                // The server turns any Exception into a rejection. Errors would take it down.
            }
        }
    }

    @Test
    public void keepsPayloadBytes() throws IOException {
        byte[] payload = animation(4, 16, 16, 2, 32, 32);
        assertArrayEquals(
            payload,
            EmojiImageLoader.sanitizeForTransfer(payload, "a.mnea", true, MAX)
                .getBytes());
    }

    private static void assertRejected(String what, byte[] payload) {
        try {
            EmojiImageLoader.validateTransfer(payload, MAX);
        } catch (IOException e) {
            return;
        }
        fail("Accepted " + what);
    }

    private static byte[] png(int width, int height) throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        for (int i = 0; i < width * height; i++) {
            image.setRGB(i % width, i / width, i * 0x01030507);
        }
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(image, "png", output);
        return output.toByteArray();
    }

    private static byte[] jpeg() throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), "jpg", output);
        return output.toByteArray();
    }

    // Claims one size and holds the pixels of another
    private static byte[] rawPng(int width, int height, int dataWidth, int dataHeight, int level) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream output = new DataOutputStream(bytes);
        output.write(new byte[] { (byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10 });
        ByteArrayOutputStream header = new ByteArrayOutputStream();
        DataOutputStream headerData = new DataOutputStream(header);
        headerData.writeInt(width);
        headerData.writeInt(height);
        headerData.write(new byte[] { 8, 6, 0, 0, 0 });
        writeChunk(output, "IHDR", header.toByteArray());
        ByteArrayOutputStream pixels = new ByteArrayOutputStream();
        try (DeflaterOutputStream deflater = new DeflaterOutputStream(pixels, new Deflater(level))) {
            byte[] row = new byte[1 + dataWidth * 4];
            for (int y = 0; y < dataHeight; y++) {
                for (int i = 1; i < row.length; i++) row[i] = (byte) (i * y);
                deflater.write(row);
            }
        }
        writeChunk(output, "IDAT", pixels.toByteArray());
        writeChunk(output, "IEND", new byte[0]);
        return bytes.toByteArray();
    }

    private static byte[] withChunk(byte[] png, String type, byte[] data) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        bytes.write(png, 0, 33);
        writeChunk(new DataOutputStream(bytes), type, data);
        bytes.write(png, 33, png.length - 33);
        return bytes.toByteArray();
    }

    private static void writeChunk(DataOutputStream output, String type, byte[] data) throws IOException {
        output.writeInt(data.length);
        byte[] name = type.getBytes("ISO-8859-1");
        output.write(name);
        output.write(data);
        CRC32 crc = new CRC32();
        crc.update(name);
        crc.update(data);
        output.writeInt((int) crc.getValue());
    }

    private static byte[] animation(int frames, int width, int height, int perRow, int atlasWidth, int atlasHeight)
        throws IOException {
        byte[] atlas = rawPng(atlasWidth, atlasHeight, atlasWidth, atlasHeight, 9);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream output = new DataOutputStream(bytes);
        output.write(new byte[] { 'M', 'N', 'E', 'A', '1' });
        output.writeInt(width);
        output.writeInt(height);
        output.writeInt(frames);
        output.writeInt(perRow);
        output.writeInt(frames);
        for (int i = 0; i < frames; i++) output.writeInt(50);
        output.writeInt(atlas.length);
        output.write(atlas);
        return bytes.toByteArray();
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] both = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, both, a.length, b.length);
        return both;
    }
}
