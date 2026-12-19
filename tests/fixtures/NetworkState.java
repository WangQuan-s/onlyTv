package cn.jiankan.livetv;

import android.content.Context;
import android.util.Log;

// Test-only stand-in for the OS network signal. Playback is still real.
final class NetworkState {
    static boolean offline(Context ignored) {
        return Log.isLoggable("OnlyTvOffline",Log.DEBUG);
    }

    // Each rising edge triggers a single transient playback failure. The
    // replacement player must not see another failure while the flag is set.
    private static boolean injected;
    static synchronized boolean injectFailure() {
        if (!Log.isLoggable("OnlyTvDrop",Log.DEBUG)) {
            injected = false;
            return false;
        }
        if (injected) return false;
        injected = true;
        Log.d("OnlyTvTiming","signal drop");
        return true;
    }
}
