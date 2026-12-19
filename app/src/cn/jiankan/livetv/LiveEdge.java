package cn.jiankan.livetv;

/** Pick a starting point only for a fresh, timestamped CCTV-1 window.
 *  Time units are milliseconds. A zero return leaves the player unchanged.
 */
final class LiveEdge {
    static long advance(long now, long start, long duration, long position) {
        if (start <= 0 || start > now || duration < 30000 || duration > 180000 ||
                position < 0 || position >= duration) return 0;
        long age = now - start - duration;
        long remaining = duration - position;
        // Reject missing/incorrect clocks, stale playlists and unexpected
        // segment layouts rather than seeking against an uncertain clock.
        if (age < 0 || age > 15000 || remaining > 23000) return 0;
        // Allow for the next playlist refresh and download. Never start in
        // the final six seconds or move an already good position backwards.
        long reserve = Math.max(6000, 17800 - age);
        long delta = Math.min(8500, remaining - reserve);
        return delta >= 1200 ? delta : 0;
    }
}
