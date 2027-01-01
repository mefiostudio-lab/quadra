package app.quadra.charts;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.annotation.NonNull;
import androidx.work.Constraints;
import androidx.work.Data;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.text.DateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Checks the strategy after each daily close, plus open trades and price alerts more often, even when Quadra is not open.
 * It downloads Kraken's candles and runs engine.js, the same rules the chart uses.
 */
public class StrategyWorker extends Worker {
    private static final String NAME = "strategy";
    private static final long DAY = 86400000L;

    public StrategyWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    /** Start or stop the background look. Signals need one download per daily close. Open trades and price alerts are checked about every 15 minutes, the shortest Android allows. */
    static void schedule(Context c, String config) {
        boolean any = false, trade = false;
        try {
            JSONObject j = new JSONObject(config);
            trade = list(j, "trades").length() > 0 || list(j, "alerts").length() > 0;
            any = trade || j.getJSONArray("items").length() > 0;
        } catch (Exception ignored) { }
        SharedPreferences p = Notes.prefs(c);
        if (!config.equals(p.getString("config", ""))) p.edit().putString("config", config).putLong("day", 0).apply();
        WorkManager w = WorkManager.getInstance(c);
        if (!any) {
            w.cancelUniqueWork(NAME);
            return;
        }
        w.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE,
                new PeriodicWorkRequest.Builder(StrategyWorker.class, trade ? 15 : 60, TimeUnit.MINUTES).setConstraints(online()).build());
    }

    static void test(Context c) {
        WorkManager.getInstance(c).enqueue(new OneTimeWorkRequest.Builder(StrategyWorker.class)
                .setInitialDelay(15, TimeUnit.SECONDS).setConstraints(online())
                .setInputData(new Data.Builder().putBoolean("test", true).build()).build());
    }

    private static JSONArray list(JSONObject config, String name) {
        JSONArray a = config.optJSONArray(name);
        return a == null ? new JSONArray() : a;
    }

    private static Constraints online() {
        return new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build();
    }

    @NonNull
    @Override
    public Result doWork() {
        Context c = getApplicationContext();
        SharedPreferences p = Notes.prefs(c);
        boolean test = getInputData().getBoolean("test", false);
        String config = p.getString("config", "");
        long now = System.currentTimeMillis(), day = now / DAY;
        if (config.isEmpty()) return Result.success();
        // once per daily close, and give Kraken five minutes to finish the candle
        boolean daily = test || (p.getLong("day", 0) != day && now % DAY >= 300000L);
        try {
            JSONObject cfg = new JSONObject(config);
            JSONArray items = cfg.getJSONArray("items"), trades = list(cfg, "trades"), alerts = list(cfg, "alerts"), data = new JSONArray(), open = new JSONArray(), near = new JSONArray();
            if (!daily && trades.length() == 0 && alerts.length() == 0) return Result.success();
            // one market that cannot be reached must not stop the others
            Map<String, JSONArray> seen = new HashMap<>();
            for (int i = 0; i < alerts.length(); i++) {
                JSONObject a = alerts.getJSONObject(i);
                String id = a.getString("src") + a.getString("pair");
                if (!seen.containsKey(id)) {
                    JSONArray b = new JSONArray();
                    try {
                        b = quarterHours(a);
                    } catch (IOException | JSONException ignored) { }
                    seen.put(id, b);
                }
                near.put(seen.get(id));
            }
            for (int i = 0; i < trades.length(); i++) {
                JSONObject it = trades.getJSONObject(i), d = new JSONObject();
                d.put("day", candles(it, 1440));
                d.put("hour", candles(it, 60));
                open.put(d);
            }
            for (int i = 0; daily && i < items.length(); i++) {
                JSONObject it = items.getJSONObject(i), d = new JSONObject();
                d.put("day", candles(it, 1440));
                d.put("week", candles(it, 10080));
                data.put(d);
            }
            String out = run(c, "JSON.stringify(bgCheck(" + config + "," + data + "," + now + "," + test
                    + ").concat(tradeCheck(" + config + "," + open + "," + now + "," + test + "), alertCheck(" + list(cfg, "alerts") + "," + near + ")))");
            JSONArray found = new JSONArray(out);
            int sent = 0;
            for (int i = 0; i < found.length(); i++) {
                JSONObject f = found.getJSONObject(i);
                if (Notes.once(c, f.getString("key"))) {
                    Notes.show(c, f.getString("title"), f.getString("text"));
                    sent++;
                }
            }
            SharedPreferences.Editor e = p.edit().putString("status", "Last background check: "
                    + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(new Date(now))
                    + (test ? " (test)." : sent == 0 ? ", nothing new." : ", " + sent + " sent."));
            if (daily && !test) e.putLong("day", day);
            e.apply();
            return Result.success();
        } catch (Exception x) {
            p.edit().putString("status", "The last background check could not finish (" + x.getMessage() + "). It will try again.").apply();
            return getRunAttemptCount() < 5 ? Result.retry() : Result.failure();
        }
    }

    /** 15-minute candles for an alert, from the same place its chart uses. */
    private static JSONArray quarterHours(JSONObject item) throws Exception {
        String src = item.getString("src"), pair = URLEncoder.encode(item.getString("pair"), "UTF-8");
        if ("kr".equals(src)) return candles(item, 15);
        String base = "bf".equals(src) ? "https://fapi.binance.com/fapi/v1/klines" : "https://data-api.binance.vision/api/v3/klines";
        return new JSONArray(fetch(base + "?symbol=" + pair + "&interval=15m&limit=700"));
    }

    private static String fetch(String url) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(15000);
        h.setReadTimeout(20000);
        h.setRequestProperty("User-Agent", "Quadra");
        try {
            return read(h.getInputStream());
        } finally {
            h.disconnect();
            Thread.sleep(300);
        }
    }

    private static JSONArray candles(JSONObject item, int minutes) throws Exception {
        String u = "https://api.kraken.com/0/public/OHLC?interval=" + minutes + "&pair=" + URLEncoder.encode(item.getString("pair"), "UTF-8")
                + (item.optInt("tok") == 1 ? "&asset_class=tokenized_asset" : "");
        JSONObject r = new JSONObject(fetch(u));
        if (r.getJSONArray("error").length() > 0) throw new IOException("Kraken: " + r.getJSONArray("error").getString(0));
        JSONObject o = r.getJSONObject("result");
        for (Iterator<String> k = o.keys(); k.hasNext(); ) {
            String n = k.next();
            if (!"last".equals(n)) return o.getJSONArray(n);
        }
        throw new IOException("no prices");
    }

    private static String read(InputStream in) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
        in.close();
        return b.toString("UTF-8");
    }

    @SuppressLint("SetJavaScriptEnabled")
    private static String run(Context c, String call) throws Exception {
        String engine = read(c.getAssets().open("engine.js"));
        CountDownLatch done = new CountDownLatch(1);
        String[] out = new String[1];
        WebView[] hold = new WebView[1];
        Handler ui = new Handler(Looper.getMainLooper());
        ui.post(() -> {
            try {
                WebView w = hold[0] = new WebView(c);
                w.getSettings().setJavaScriptEnabled(true);
                w.setWebViewClient(new WebViewClient() {
                    private boolean ran;

                    @Override
                    public void onPageFinished(WebView v, String url) {
                        if (ran) return;
                        ran = true;
                        v.evaluateJavascript(call, r -> {
                            out[0] = r;
                            done.countDown();
                        });
                    }
                });
                w.loadDataWithBaseURL("https://quadra.invalid/", "<script>" + engine + "</script>", "text/html", "utf-8", null);
            } catch (RuntimeException x) {
                done.countDown();
            }
        });
        boolean ok = done.await(60, TimeUnit.SECONDS);
        ui.post(() -> { if (hold[0] != null) hold[0].destroy(); });
        Object v = ok && out[0] != null ? new JSONTokener(out[0]).nextValue() : null;
        if (!(v instanceof String)) throw new Exception("the rules did not run");
        return (String) v;
    }
}
