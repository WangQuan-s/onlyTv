package cn.jiankan.livetv;

/** Pick a starting point only for a fresh, timestamped live window.
 *  Time units are milliseconds. A zero return leaves the player unchanged.
 */
final class LiveEdge {
    static long retryDelay(long age,long sequence,long lastRetry) {
        if (sequence < 0 || sequence == lastRetry || age < 14500 || age > 20500) return 0;
        return Math.max(350,Math.min(1650,18100-age));
    }

    // A second lookup is useful only when the first received the same
    // valid playlist quickly. Bound the combined waits, even on a slow TV.
    static long lastChance(long age,long waited) {
        if (age < 17000 || age >= 19000 || waited < 0 || waited > 2200) return 0;
        return Math.min(950,Math.min(19350-age,2550-waited));
    }

    static long refresh(long now,long start,long duration,long segment) {
        if (segment < 9000 || segment > 11000 || start<=0 || now<start ||
                duration<30000 || duration>180000) return 0;
        long age = now - start - duration;
        if (age < 7000 || age > 19000) return 0;
        return Math.max(3500,16500-age);
    }

    // A 10-second refresh just ahead of publication can get the identical
    // playlist and incur a further half-segment wait. On unusually fresh
    // snapshots delay the next poll slightly. If a reload arrives late,
    // realign the next poll before the remaining buffer runs out.
    static long followUp(long now,long start,long duration,long segment,boolean recentlyLate) {
        if (segment < 9000 || segment > 11000 || start<=0 || now<start ||
                duration<30000 || duration>180000) return 0;
        long age = now-start-duration;
        long phase = recentlyLate ? 7800 : 6600;
        if (age >= phase+1000 && age <= 15000) return Math.max(5500,10000+phase-age);
        return age>=4000 && age<phase-250 ? Math.min(11400,10000+phase-age) : 0;
    }

    // Only approach the live edge when the first snapshot actually has
    // an earlier refresh. Keep the whole reload interval plus download room.
    // If the original start would discard nearly a whole segment, prefer
    // its successor's exact boundary, provided it is already old enough.
    static long start(long now,long start,long duration,long position,long segment,long refresh) {
        long advance = advance(now,start,duration,position);
        if (segment < 9000 || segment > 11000) return advance;
        long age = now - start - duration;
        if (refresh >= 3500 && refresh < 10000 && refresh(now,start,duration,segment) != 0 &&
                position >= 0 && position < duration && duration-position <= segment+50) {
            // A late publication may also mean the next delivery will be
            // slow. Gradually increase headroom to six seconds as age grows.
            long reserve = age>14000 ? Math.min(6000,5000+(age-14000)/2) : 19100-age;
            long jump = duration-position - Math.max(reserve,refresh+1500);
            return jump>=850 ? jump : 0;
        }
        if (advance == 0 || duration-position<=segment+50) return 0;
        long skip = duration - position - segment;
        if (skip >= 1200 && skip <= 11000 && age + segment >= 18900 && skip-advance <= 1800
                && segment >= refresh+1100) return skip;
        long safe = Math.min(advance,duration-position-Math.max(19000-age,refresh+1100));
        return safe >= 1200 ? safe : 0;
    }

    static long advance(long now, long start, long duration, long position) {
        if (start <= 0 || start > now || duration < 30000 || duration > 180000 ||
                position < 0 || position >= duration) return 0;
        long age = now - start - duration;
        long remaining = duration - position;
        // Reject missing/incorrect clocks, stale playlists and unexpected
        // segment layouts rather than seeking against an uncertain clock.
        if (age < 0 || age > 15000 || remaining > 23000) return 0;
        // Conservative fallback for an unfamiliar segment layout. Do not
        // move backwards or consume the final 7.5 seconds.
        long reserve = Math.max(7500, 15900 - age);
        long delta = Math.min(8500, remaining - reserve);
        return delta >= 1200 ? delta : 0;
    }
}
