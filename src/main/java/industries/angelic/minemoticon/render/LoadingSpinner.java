package industries.angelic.minemoticon.render;

import net.minecraft.client.renderer.Tessellator;

import org.lwjgl.opengl.GL11;

// Wawel Auth's loading spinner: a pixel arc that turns around a ring, its tail fading out. Drawn in
// code, one pixel per GUI unit, so it stays sharp at every GUI scale.
public final class LoadingSpinner {

    public static final int SIZE = 7;

    // The ring's pixels on a 7 by 7 grid, clockwise from the top middle
    private static final int[][] RING = { { 3, 0 }, { 4, 0 }, { 5, 1 }, { 6, 2 }, { 6, 3 }, { 6, 4 }, { 5, 5 },
        { 4, 6 }, { 3, 6 }, { 2, 6 }, { 1, 5 }, { 0, 4 }, { 0, 3 }, { 0, 2 }, { 1, 1 }, { 2, 0 } };
    // Pixels in the turning arc, from its head to the faded end of its tail; the rest of the ring is the gap
    private static final int ARC = 11;
    private static final long STEP_MS = 60L;

    private LoadingSpinner() {}

    // Centers the spinner in the emoji-sized box at x, y
    public static void drawInEmojiBox(float x, float y, float brightness) {
        int inset = (int) (EmojiRenderer.EMOJI_SIZE - SIZE) / 2;
        draw(x + inset, y + inset, brightness);
    }

    public static void draw(float x, float y, float brightness) {
        boolean textureWasEnabled = GL11.glIsEnabled(GL11.GL_TEXTURE_2D);
        boolean blendWasEnabled = GL11.glIsEnabled(GL11.GL_BLEND);
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);

        int head = (int) (System.currentTimeMillis() / STEP_MS % RING.length);
        Tessellator tessellator = Tessellator.instance;
        tessellator.startDrawingQuads();
        for (int i = 0; i < ARC; i++) {
            int[] pixel = RING[(head - i + RING.length) % RING.length];
            float px = x + pixel[0];
            float py = y + pixel[1];
            tessellator.setColorRGBA_F(brightness, brightness, brightness, (float) (ARC - i) / ARC);
            tessellator.addVertex(px, py + 1, 0.0);
            tessellator.addVertex(px + 1, py + 1, 0.0);
            tessellator.addVertex(px + 1, py, 0.0);
            tessellator.addVertex(px, py, 0.0);
        }
        tessellator.draw();

        GL11.glColor4f(1.0f, 1.0f, 1.0f, 1.0f);
        if (textureWasEnabled) {
            GL11.glEnable(GL11.GL_TEXTURE_2D);
        }
        if (!blendWasEnabled) {
            GL11.glDisable(GL11.GL_BLEND);
        }
    }
}
