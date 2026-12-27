package com.dagachy.tailremote;

import android.hardware.display.VirtualDisplay;
import android.media.MediaCodec;
import android.media.MediaCodecInfo.CodecProfileLevel;
import android.media.MediaCodecInfo.EncoderCapabilities;
import android.media.MediaFormat;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import android.view.Surface;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/** One viewer: the WebRTC transport plus the H.264 encoder fed by the screen mirror. */
final class Session implements Native.Listener {
    static final int MAX_BITRATE = 12_000_000;
    private static final int MAX_EDGE = 1920, FPS = 60;

    final String id;
    final long grant;
    private final VirtualDisplay mirror;
    private final Runnable onClosed;
    private final HandlerThread thread = new HandlerThread("session");
    private final Handler handler;
    private long peer;
    private MediaCodec codec;
    private Surface surface;
    private byte[] parameterSets = new byte[0];
    private int width, height, dpi, bitrate = 6_000_000;
    private volatile boolean connected, closed;

    Session(String id, long grant, VirtualDisplay mirror, Runnable onClosed) {
        this.id = id;
        this.grant = grant;
        this.mirror = mirror;
        this.onClosed = onClosed;
        thread.start();
        handler = new Handler(thread.getLooper());
        peer = Native.create(this, MAX_BITRATE);
    }

    synchronized String answer(String offer, String hostIp, boolean tailscaleOnly, int screenWidth,
                               int screenHeight, int screenDpi) throws Exception {
        if (peer == 0 || closed) return null;
        String sdp = Native.offer(peer, offer, hostIp, tailscaleOnly);
        if (sdp != null) startEncoder(screenWidth, screenHeight, screenDpi);
        return sdp;
    }

    synchronized int port() { return peer == 0 ? 0 : Native.port(peer); }

    /** Also used when the screen rotates. */
    synchronized void startEncoder(int screenWidth, int screenHeight, int screenDpi) throws Exception {
        if (closed) return;
        stopEncoder();
        float scale = Math.min(1f, (float) MAX_EDGE / Math.max(screenWidth, screenHeight));
        width = Math.round(screenWidth * scale) & ~15;
        height = Math.round(screenHeight * scale) & ~15;
        dpi = Math.max(1, Math.round(screenDpi * scale));

        MediaFormat format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height);
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                android.media.MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        format.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
        format.setInteger(MediaFormat.KEY_FRAME_RATE, FPS);
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 10);
        format.setInteger(MediaFormat.KEY_PROFILE, CodecProfileLevel.AVCProfileBaseline);
        format.setInteger(MediaFormat.KEY_LEVEL, CodecProfileLevel.AVCLevel42);
        format.setInteger(MediaFormat.KEY_BITRATE_MODE, EncoderCapabilities.BITRATE_MODE_VBR);
        format.setInteger(MediaFormat.KEY_PRIORITY, 0);
        // A still screen produces no new frames; repeat so a joining viewer gets a picture.
        format.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000);

        codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        codec.setCallback(new MediaCodec.Callback() {
            @Override public void onInputBufferAvailable(MediaCodec c, int index) { }
            @Override public void onOutputBufferAvailable(MediaCodec c, int index, MediaCodec.BufferInfo info) {
                deliver(c, index, info);
            }
            @Override public void onError(MediaCodec c, MediaCodec.CodecException e) {
                Log.e("TailRemote", "encoder failed", e);
                close();
            }
            @Override public void onOutputFormatChanged(MediaCodec c, MediaFormat f) { }
        }, handler);
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        surface = codec.createInputSurface();
        codec.start();
        mirror.resize(width, height, dpi);
        mirror.setSurface(surface);
    }

    private synchronized void deliver(MediaCodec c, int index, MediaCodec.BufferInfo info) {
        if (c != codec || closed) return;
        try {
            ByteBuffer buffer = c.getOutputBuffer(index);
            if (buffer == null) return;
            boolean config = (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0;
            boolean key = (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;
            int prefix = key && !config ? parameterSets.length : 0;
            byte[] data = new byte[prefix + info.size];
            System.arraycopy(parameterSets, 0, data, 0, prefix);
            buffer.position(info.offset);
            buffer.get(data, prefix, info.size);
            if (config) parameterSets = data;
            else if (connected) Native.sendVideo(peer, data, info.presentationTimeUs, key);
        } finally {
            c.releaseOutputBuffer(index, false);
        }
    }

    private void stopEncoder() {
        mirror.setSurface(null);
        if (codec != null) {
            try { codec.stop(); } catch (IllegalStateException ignored) { }
            codec.release();
            codec = null;
        }
        if (surface != null) {
            surface.release();
            surface = null;
        }
    }

    private synchronized void parameter(String name, int value) {
        if (codec == null) return;
        Bundle b = new Bundle();
        b.putInt(name, value);
        codec.setParameters(b);
    }

    @Override public void onEvent(int what, int value) {
        // Never take the session lock on the I/O thread: destroy() joins it while holding the lock.
        handler.post(() -> {
            synchronized (this) {
                if (closed) return;
                if (what == CONNECTED) {
                    Native.startClock(peer);
                    connected = true;
                    parameter(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
                } else if (what == KEYFRAME) {
                    parameter(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
                } else if (what == BITRATE) {
                    bitrate = Math.max(300_000, Math.min(MAX_BITRATE, value));
                    parameter(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, bitrate);
                } else if (what == DISCONNECTED) {
                    close();
                }
            }
        });
    }

    @Override public void onMessage(byte[] data) {
        if (closed || data.length == 0) return;
        if (data[0] >= 1 && data[0] <= 8) {
            InputService.receive(data);
        } else if ("request-keyframe".equals(new String(data, StandardCharsets.UTF_8))) {
            onEvent(KEYFRAME, 0);
        }
    }

    synchronized void sendText(String text) {
        if (peer != 0 && !closed) Native.sendText(peer, text);
    }

    synchronized void close() {
        if (closed) return;
        closed = true;
        InputService.release();
        stopEncoder();
        if (peer != 0) Native.destroy(peer);
        peer = 0;
        thread.quitSafely();
        onClosed.run();
    }
}
