package cn.jiankan.livetv;

import android.content.Context;
import android.util.Log;

// Test-only stand-in for the OS network signal. Playback is still real.
final class NetworkState {
    static boolean offline(Context ignored) {
        return Log.isLoggable("OnlyTvOffline",Log.DEBUG);
    }
}
