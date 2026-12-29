package industries.angelic.minemoticon.config;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ScaledResolution;

import org.lwjgl.input.Mouse;

/** Absolute thumb position from the physical pointer. Keep the grab point across frame and tick boundaries. */
final class ThumbDrag {

    private double origin, perPixel;
    private int limit, scale;

    public boolean active() {
        return limit > 0;
    }

    public void begin(int top, int height, int thumb, double current, int max) {
        int travel = height - thumb;
        if (max <= 0 || travel <= 0) return;
        Minecraft mc = Minecraft.getMinecraft();
        scale = new ScaledResolution(mc, mc.displayWidth, mc.displayHeight).getScaleFactor();
        limit = max;
        perPixel = (double) max / travel;
        double y = pointer(Mouse.getEventY());
        double offset = y - top - current / perPixel;
        origin = offset < 0 || offset >= thumb ? top + thumb / 2.0 : y - current / perPixel;
    }

    private double pointer(int raw) {
        return (Minecraft.getMinecraft().displayHeight - raw - 0.5) / scale;
    }

    public float position(boolean release) {
        double y = pointer(release ? Mouse.getEventY() : Mouse.getY());
        float next = (float) Math.max(0, Math.min(limit, (y - origin) * perPixel));
        if (release || !Mouse.isButtonDown(0)) stop();
        return next;
    }

    public void stop() {
        limit = 0;
    }
}
