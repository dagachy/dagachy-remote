package com.dagachy.tailremote;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.accessibilityservice.InputMethod;
import android.graphics.Path;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.hardware.display.DisplayManager;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * Turns the viewer's input frames (web/input-sender.js) into gestures and key input.
 * Left button: tap, long press and drag. Right button: Back. Middle button: Home.
 */
public final class InputService extends AccessibilityService {
    private static volatile InputService instance;
    private final Handler main = new Handler(Looper.getMainLooper());

    static boolean enabled() { return instance != null; }

    static void receive(byte[] data) {
        InputService s = instance;
        if (s != null) s.main.post(() -> {
            try {
                s.apply(ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN));
            } catch (RuntimeException e) {
                android.util.Log.w("TailRemote", "input ignored", e);
            }
        });
    }

    static void release() {
        InputService s = instance;
        if (s != null) s.main.post(() -> { if (s.pressed) s.lift(s.x, s.y); });
    }

    @Override protected void onServiceConnected() { instance = this; }
    @Override public boolean onUnbind(android.content.Intent intent) {
        instance = null;
        return super.onUnbind(intent);
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) { }
    @Override public void onInterrupt() { }

    // ---- pointer ----
    // A click is sent as one complete tap. Only a drag or a held button becomes a continuing
    // stroke: a tap built from continued segments can stretch into a long press.
    private static final int HOLD_MS = 250, TAP_MS = 40;
    private boolean pressed, streaming, lifting, busy;
    private float x, y, sentX, sentY;
    private GestureDescription.StrokeDescription stroke;
    private final Runnable hold = this::startStroke;

    private void press(float px, float py) {
        main.removeCallbacks(hold);
        x = sentX = px;
        y = sentY = py;
        pressed = true;
        streaming = lifting = busy = false;
        stroke = null;
        main.postDelayed(hold, HOLD_MS);
    }

    private void move(float px, float py) {
        x = px;
        y = py;
        float slop = 8 * screen().density;
        if (!streaming && Math.hypot(x - sentX, y - sentY) > slop) startStroke();
    }

    private void startStroke() {
        main.removeCallbacks(hold);
        if (!pressed || streaming) return;
        streaming = true;
        segment();
    }

    private void lift(float px, float py) {
        main.removeCallbacks(hold);
        x = px;
        y = py;
        pressed = false;
        if (streaming) {
            lifting = true;
            if (!busy) segment();
            return;
        }
        Path path = new Path();
        path.moveTo(sentX, sentY);
        dispatchGesture(new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, TAP_MS)).build(), null, null);
    }

    private void segment() {
        Path path = new Path();
        path.moveTo(sentX, sentY);
        if (x != sentX || y != sentY) path.lineTo(x, y);
        boolean more = !lifting;
        stroke = stroke == null ? new GestureDescription.StrokeDescription(path, 0, 20, more)
                : stroke.continueStroke(path, 0, 20, more);
        sentX = x;
        sentY = y;
        busy = true;
        GestureDescription.StrokeDescription mine = stroke;
        boolean accepted = dispatchGesture(new GestureDescription.Builder().addStroke(mine).build(),
                new GestureResultCallback() {
                    @Override public void onCompleted(GestureDescription g) { next(mine); }
                    @Override public void onCancelled(GestureDescription g) {
                        if (mine == stroke) { busy = pressed = streaming = lifting = false; stroke = null; }
                    }
                }, main);
        if (!accepted) { busy = pressed = streaming = lifting = false; stroke = null; }
    }

    private void next(GestureDescription.StrokeDescription finished) {
        if (finished != stroke) return;
        busy = false;
        if (!finished.willContinue()) {
            stroke = null;
            streaming = lifting = false;
        } else {
            // Holding still keeps the stroke alive, which is what makes a long press.
            segment();
        }
    }

    // ---- wheel: collect deltas and replay them as one swipe ----
    private float wheelX, wheelY, wheelDx, wheelDy;
    private boolean wheelQueued;

    private final Runnable swipe = () -> {
        wheelQueued = false;
        DisplayMetrics m = screen();
        float dx = Math.max(-m.widthPixels / 3f, Math.min(m.widthPixels / 3f, wheelDx));
        float dy = Math.max(-m.heightPixels / 3f, Math.min(m.heightPixels / 3f, wheelDy));
        wheelDx = wheelDy = 0;
        if (pressed || (Math.abs(dx) < 1 && Math.abs(dy) < 1)) return;
        Path path = new Path();
        path.moveTo(wheelX, wheelY);
        // Content follows the finger, so it moves against the wheel delta.
        path.lineTo(Math.max(0, Math.min(m.widthPixels - 1, wheelX - dx)),
                Math.max(0, Math.min(m.heightPixels - 1, wheelY - dy)));
        dispatchGesture(new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 90)).build(), null, null);
    };

    private DisplayMetrics screen() {
        DisplayMetrics m = new DisplayMetrics();
        getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(m);
        return m;
    }

    private float pixel(int u16, int size) {
        return Math.min(size - 1, (u16 & 0xffff) / 65535f * size);
    }

    private void apply(ByteBuffer b) {
        int op = b.get(0);
        DisplayMetrics m = screen();
        if (op == 1) {
            if (pressed) move(pixel(b.getShort(2), m.widthPixels), pixel(b.getShort(4), m.heightPixels));
        } else if (op == 2 || op == 3) {
            int button = b.get(2);
            float px = pixel(b.getShort(3), m.widthPixels), py = pixel(b.getShort(5), m.heightPixels);
            if (button == 0) {
                if (op == 2) press(px, py);
                else if (pressed) lift(px, py);
            } else if (op == 2) {
                performGlobalAction(button == 1 ? GLOBAL_ACTION_HOME : GLOBAL_ACTION_BACK);
            }
        } else if (op == 4) {
            int flags = b.get(2);
            float scale = (flags & 1) != 0 ? 1 : 40;
            wheelX = (flags & 2) != 0 ? pixel(b.getShort(3), m.widthPixels) : m.widthPixels / 2f;
            wheelY = (flags & 2) != 0 ? pixel(b.getShort(5), m.heightPixels) : m.heightPixels / 2f;
            wheelDx += b.getFloat(7) * scale;
            wheelDy += b.getFloat(11) * scale;
            if (!wheelQueued) {
                wheelQueued = true;
                main.postDelayed(swipe, 100);
            }
        } else if (op == 5 || op == 6) {
            int length = b.get(3) & 0xff;
            String code = new String(b.array(), 4, length, StandardCharsets.UTF_8);
            key(op == 5, code, b.get(1));
        } else if (op == 7) {
            // BIN_TEXT: opcode, u16 length, UTF-8 text.
            text(new String(b.array(), 3, b.getShort(1) & 0xffff, StandardCharsets.UTF_8));
        }
    }

    // ---- keyboard ----
    private void key(boolean down, String code, int modifiers) {
        if (down && code.equals("Escape")) {
            performGlobalAction(GLOBAL_ACTION_BACK);
            return;
        }
        int keyCode = Keys.code(code);
        if (keyCode == 0) return;
        if (Build.VERSION.SDK_INT >= 33) {
            InputMethod method = getInputMethod();
            InputMethod.AccessibilityInputConnection input =
                    method == null ? null : method.getCurrentInputConnection();
            if (input == null) return;
            long now = SystemClock.uptimeMillis();
            input.sendKeyEvent(new KeyEvent(now, now, down ? KeyEvent.ACTION_DOWN : KeyEvent.ACTION_UP,
                    keyCode, 0, Keys.meta(modifiers)));
        } else if (down) {
            if (code.equals("Backspace")) edit("", true);
            else if (code.equals("Enter")) edit("\n", false);
            else {
                char c = Keys.character(code, (Keys.meta(modifiers) & KeyEvent.META_SHIFT_ON) != 0);
                if (c != 0) edit(String.valueOf(c), false);
            }
        }
    }

    private void text(String value) {
        if (Build.VERSION.SDK_INT >= 33) {
            InputMethod method = getInputMethod();
            InputMethod.AccessibilityInputConnection input =
                    method == null ? null : method.getCurrentInputConnection();
            if (input != null) input.commitText(value, 1, null);
        } else {
            edit(value, false);
        }
    }

    /** Fallback before Android 13: rewrite the focused field's text around its selection. */
    private void edit(String insert, boolean backspace) {
        AccessibilityNodeInfo node = findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (node == null || !node.isEditable() || node.isPassword()) return;
        CharSequence old = node.isShowingHintText() || node.getText() == null ? "" : node.getText();
        int start = node.getTextSelectionStart(), end = node.getTextSelectionEnd();
        if (start < 0 || end < 0 || start > old.length() || end > old.length()) start = end = old.length();
        if (backspace && start == end) {
            if (start == 0) return;
            start -= Character.charCount(Character.codePointBefore(old, start));
        }
        String next = old.subSequence(0, start) + insert + old.subSequence(end, old.length());
        Bundle arguments = new Bundle();
        arguments.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, next);
        node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments);
        Bundle cursor = new Bundle();
        cursor.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, start + insert.length());
        cursor.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, start + insert.length());
        node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, cursor);
    }
}
