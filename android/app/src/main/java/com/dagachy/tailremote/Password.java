package com.dagachy.tailremote;

import android.content.Context;
import android.content.SharedPreferences;

/** Only the Argon2id verifier is stored, never the password. */
final class Password {
    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("host", Context.MODE_PRIVATE);
    }
    static String record(Context c) { return prefs(c).getString("password", ""); }
    static void save(Context c, String record) { prefs(c).edit().putString("password", record).apply(); }
}
