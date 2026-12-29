package industries.angelic.minemoticon.config;

import industries.angelic.minemoticon.compat.ScrollAxis;

/** A single position shared by the cards, their hit boxes and the scrollbar. */
final class ListScroll {

    private final ScrollAxis axis = new ScrollAxis();
    private final ThumbDrag thumb = new ThumbDrag();
    private float position;
    private int target;

    void wheel(int step, int max) {
        if (!thumb.active() && !axis.wheel(position, step, max)) {
            target = Math.max(0, Math.min(max, target + step));
        }
    }

    // Keep the original tick-based easing only when Scrolling Extras isn't driving the list.
    void tick() {
        if (!axis.isMoving()) {
            position = Math.abs(position - target) < 0.5F ? target : position + (target - position) * 0.35F;
        }
    }

    void grab(int top, int height, int max) {
        axis.stop();
        int length = Math.max(12, (int) (height * ((float) height / (height + max))));
        thumb.begin(top, height, length, position, max);
    }

    void release() {
        if (thumb.active()) snapTo(Math.round(thumb.position(true)));
    }

    void beginFrame(int max) {
        if (thumb.active()) snapTo(Math.min(max, Math.round(thumb.position(false))));
        if (axis.isMoving()) {
            position = axis.position(position, max);
            target = rendered();
        }
    }

    int rendered() {
        return Math.round(position);
    }

    int target() {
        return target;
    }

    void clampTo(int max) {
        position = Math.min(position, max);
        target = Math.min(target, max);
    }

    void snapTo(int value) {
        axis.stop();
        position = target = value;
    }
}
