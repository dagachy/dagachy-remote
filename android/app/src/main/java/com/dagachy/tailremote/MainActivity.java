package com.dagachy.tailremote;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.nio.charset.StandardCharsets;

public final class MainActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView state;
    private Button start, access, save;
    private EditText password;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);
        column.setPadding(pad, pad * 2, pad, pad);

        state = new TextView(this);
        state.setTextSize(18);
        state.setTextIsSelectable(true);
        column.addView(state);

        password = new EditText(this);
        password.setHint(R.string.password_hint);
        password.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        column.addView(password);

        save = button(column, R.string.save_password, () -> {
            byte[] bytes = password.getText().toString().getBytes(StandardCharsets.UTF_8);
            String record = Native.hashPassword(bytes);
            if (record == null) {
                toast(R.string.password_rule);
                return;
            }
            Password.save(this, record);
            password.setText("");
            boolean wasSharing = HostService.running;
            if (wasSharing) stopService(new Intent(this, HostService.class));
            toast(wasSharing ? R.string.password_saved_stopped : R.string.password_saved);
        });
        access = button(column, R.string.open_accessibility,
                () -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        start = button(column, R.string.start, () -> {
            if (HostService.running) {
                stopService(new Intent(this, HostService.class));
            } else if (Password.record(this).isEmpty()) {
                toast(R.string.password_first);
            } else {
                startActivityForResult(getSystemService(MediaProjectionManager.class)
                        .createScreenCaptureIntent(), 1);
            }
        });
        ScrollView scroll = new ScrollView(this);
        scroll.addView(column);
        // Android 15 draws behind the system bars and keyboard, so keep the content clear of them.
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        setContentView(scroll);
        if (Build.VERSION.SDK_INT >= 33)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2);
    }

    private Button button(LinearLayout parent, int label, Runnable action) {
        Button b = new Button(this);
        b.setText(label);
        b.setOnClickListener(v -> action.run());
        parent.addView(b);
        return b;
    }

    private void toast(int text) { Toast.makeText(this, text, Toast.LENGTH_LONG).show(); }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        if (request != 1 || result != RESULT_OK) return;
        startForegroundService(new Intent(this, HostService.class)
                .putExtra(HostService.EXTRA_RESULT, result)
                .putExtra(HostService.EXTRA_DATA, data));
    }

    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            state.setText(HostService.running ? getString(R.string.open_at, HostService.status)
                    : HostService.status.isEmpty() ? getString(R.string.stopped) : HostService.status);
            start.setText(HostService.running ? R.string.stop : R.string.start);
            // Android blanks a screen with a password field in the capture, which would leave
            // the viewer nothing to click. Stop sharing to change the password.
            int visibility = HostService.running ? View.GONE : View.VISIBLE;
            password.setVisibility(visibility);
            save.setVisibility(visibility);
            access.setText(InputService.enabled() ? R.string.accessibility_on : R.string.open_accessibility);
            handler.postDelayed(this, 1000);
        }
    };

    @Override protected void onResume() {
        super.onResume();
        refresh.run();
    }

    @Override protected void onPause() {
        handler.removeCallbacks(refresh);
        super.onPause();
    }
}
