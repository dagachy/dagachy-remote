package com.dagachy.tailremote;

final class Native {
    static { System.loadLibrary("tailremote"); }

    /** Called on the transport's I/O thread. */
    interface Listener {
        int CONNECTED = 1, DISCONNECTED = 2, KEYFRAME = 3, BITRATE = 4;
        void onEvent(int what, int value);
        void onMessage(byte[] data);
    }

    static native long create(Listener listener, int maxBitrate);
    static native String offer(long peer, String sdp, String hostIp, boolean tailscaleOnly);
    static native int port(long peer);
    static native void startClock(long peer);
    static native void sendVideo(long peer, byte[] annexB, long ptsUs, boolean key);
    static native void sendText(long peer, String text);
    static native void destroy(long peer);

    static native String hashPassword(byte[] password);
    static native long authCreate(String record);
    static native void authFree(long auth);
    static native boolean authLive(long auth, long id);
    static native String[] authRoute(long auth, String peer, String method, String path,
                                     String session, byte[] body);
}
