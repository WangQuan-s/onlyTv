package cn.jiankan.livetv;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;

final class NetworkState {
    static boolean injectFailure() { return false; } // Replaced only by the emulator fixture.

    // Keep API 21 compatibility. A failed system connectivity probe does not
    // imply that the TV cannot reach a Chinese broadcaster.
    @SuppressWarnings("deprecation")
    static boolean offline(Context context) {
        try {
            ConnectivityManager manager = (ConnectivityManager)
                context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (manager == null) return false;
            NetworkInfo network = manager.getActiveNetworkInfo();
            return network == null || !network.isConnected();
        } catch (RuntimeException unavailable) {
            return false;
        }
    }
}
