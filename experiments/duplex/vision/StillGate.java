package cn.xiaojing.duo;

/** One approved window, on the reader's owner thread. Gate only passive captures. */
final class StillGate {
    private int[] anchor;
    private long since, next;

    // Check after the normal schedule, never instead of expiry, visibility or version checks.
    long earliest(long scheduled) { return Math.max(scheduled, next); }

    // Only immutable signatures from completed captures. Keep the original, not a drifting pair.
    void observe(int[] key, long now, boolean video) {
        if (!WatchFrames.usable(key)) {
            wake();
        } else if (!PageHistory.sameLine(key, anchor)) {
            anchor = key;
            since = next = now;
        } else if (now - since >= 12000) {
            next = now + (video ? 6800 : 3000);
        }
    }

    // Optional probe of a NEW local thumbnail. A hit still has to pass the regular frame checks.
    boolean subtitle(int[] key) {
        if (anchor == null || key == null || key.length != anchor.length) return false;
        int changes = 0, left = 80, right = -1;
        for (int y = 32; y < 45; y++) for (int x = 4; x < 75; x++) {
            int i = y * 80 + x;
            if (Math.abs(key[i] - anchor[i]) < 145) continue;
            left = Math.min(left, x);
            right = Math.max(right, x);
            if (++changes >= 7 && right - left >= 15) return true;
        }
        return false;
    }

    // Manual grabs bypass earliest(). On seek, revoke or source change discard the whole instance.
    void wake() { anchor = null; since = next = 0; }
}
