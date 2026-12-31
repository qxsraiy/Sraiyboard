package cn.xtay.sraiy.board;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import org.json.JSONObject;

/**
 * Manifest-declared on-demand receiver for the status-bar module.
 * It is NOT a service and does not keep a background process:
 * Sraiy broadcasts ACTION_STATUS_UPDATE to cn.xtay.sraiy.board and this receiver
 * temporarily wakes for the broadcast, caches the state, forwards it to SystemUI,
 * then the process may be reclaimed normally.
 */
public class StatusReceiver extends BroadcastReceiver {
    public static final String ACTION_STATUS_UPDATE = "cn.xtay.sraiy.ACTION_STATUS_UPDATE";
    public static final String ACTION_RESP_STATUS = "cn.xtay.sraiy.api.RESP_STATUS";
    public static final String ACTION_REQ_PUSH = "cn.xtay.sraiy.board.REQ_PUSH";
    public static final String ACTION_STATUS_PUSH = "cn.xtay.sraiy.board.STATUS_PUSH";
    public static final String SYSTEM_UI_PACKAGE = "com.android.systemui";
    public static final String MAIN_PACKAGE = "cn.xtay.sraiy";
    private static final String PREFS = "statusbar_bridge_cache";
    private static final int MAX_JSON = 12000;

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null || intent.getAction() == null) return;
        try {
            String action = intent.getAction();
            if (ACTION_STATUS_UPDATE.equals(action)) {
                String json = intent.getStringExtra("status_json");
                if (validJson(json)) {
                    boolean online = intent.getBooleanExtra("is_online", true);
                    long ts = extractTimestamp(json, System.currentTimeMillis());
                    save(context, json, online, ts);
                    pushToSystemUi(context, json, online, ts);
                }
            } else if (ACTION_RESP_STATUS.equals(action)) {
                String json = intent.getStringExtra("data");
                if (validJson(json)) {
                    boolean online = intent.getBooleanExtra("is_online", false);
                    long ts = intent.getLongExtra("last_update", System.currentTimeMillis());
                    save(context, json, online, ts);
                    pushToSystemUi(context, json, online, ts);
                }
            } else if (ACTION_REQ_PUSH.equals(action)) {
                SharedPreferences p = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
                String json = p.getString("status_json", "");
                boolean online = p.getBoolean("is_online", true);
                long ts = p.getLong("last_update", 0L);
                if (validJson(json)) pushToSystemUi(context, json, online, ts);
                // Ask Sraiy for a fresh cached copy (explicit broadcast wakes its exported receiver on demand).
                try {
                    Intent req = new Intent("cn.xtay.sraiy.api.REQ_STATUS");
                    req.setPackage(MAIN_PACKAGE);
                    context.sendBroadcast(req);
                } catch (Throwable ignored) { }
            }
        } catch (Throwable ignored) { }
    }

    private static boolean validJson(String json) {
        if (json == null || json.isEmpty() || json.length() > MAX_JSON) return false;
        try { new JSONObject(json); return true; } catch (Throwable t) { return false; }
    }

    private static long extractTimestamp(String json, long fallback) {
        try {
            long ts = new JSONObject(json).optLong("timestamp", 0L);
            if (ts <= 0) return fallback;
            return ts < 100000000000L ? ts * 1000L : ts;
        } catch (Throwable t) { return fallback; }
    }

    private static void save(Context context, String json, boolean online, long ts) {
        context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString("status_json", json).putBoolean("is_online", online).putLong("last_update", ts).apply();
    }

    private static void pushToSystemUi(Context context, String json, boolean online, long ts) {
        try {
            Intent out = new Intent(ACTION_STATUS_PUSH);
            out.setPackage(SYSTEM_UI_PACKAGE);
            out.putExtra("status_json", json);
            out.putExtra("is_online", online);
            out.putExtra("last_update", ts);
            context.sendBroadcast(out);
        } catch (Throwable ignored) { }
    }
}
