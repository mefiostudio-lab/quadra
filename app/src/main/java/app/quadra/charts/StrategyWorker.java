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
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Checks the strategy after each daily close, plus open trades and price alerts more often, even when Quadra is not open.
 * It downloads Kraken's candles and runs engine.js, the same rules the chart uses.
 */
public class StrategyWorker extends Worker {
    private static final String NAME = "strategy";
    private static final long DAY = 86400000L;
    /** Tickers read by the rules in one go, to keep memory use small. */
    private static final int BATCH = 10;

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
        if (!config.equals(p.getString("config", ""))) p.edit().putString("config", config).apply();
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
        try {
            JSONObject cfg = new JSONObject(config);
            // Once per daily close for each ticker. Give Kraken five minutes to finish the candle, and wait for the hour the person chose.
            Set<String> got = new HashSet<>(p.getLong("gotDay", 0) == day ? p.getStringSet("got", new HashSet<>()) : new HashSet<>());
            boolean daily = test || (now % DAY >= 300000L && Calendar.getInstance().get(Calendar.HOUR_OF_DAY) >= cfg.optInt("quiet", 0));
            JSONArray all = cfg.getJSONArray("items"), items = new JSONArray(), trades = list(cfg, "trades"), alerts = list(cfg, "alerts"), data = new JSONArray(), open = new JSONArray(), near = new JSONArray();
            for (int i = 0; daily && i < all.length(); i++)
                if (test || !got.contains(key(all.getJSONObject(i)))) items.put(all.getJSONObject(i));
            daily = items.length() > 0;
            if (!daily && trades.length() == 0 && alerts.length() == 0) return Result.success();
            // one market that cannot be reached must not stop the others
            Map<String, JSONArray> seen = new HashMap<>();
            for (int i = 0; i < alerts.length(); i++) {
                JSONObject a = alerts.getJSONObject(i);
                String id = a.getString("src") + a.getString("pair");
                if (!seen.containsKey(id)) {
                    JSONArray b = new JSONArray();
                    try {
                        b = candles(a, 15);
                    } catch (IOException | JSONException ignored) { }
                    seen.put(id, b);
                }
                near.put(seen.get(id));
            }
            int missed = 0;
            for (int i = 0; i < trades.length(); i++) {
                JSONObject it = trades.getJSONObject(i), d = new JSONObject();
                try {
                    d.put("day", candles(it, 1440));
                    d.put("hour", candles(it, 60));
                } catch (IOException | JSONException x) {
                    d = new JSONObject();
                    missed++;
                }
                open.put(d);
            }
            int failed = 0, read = 0, size = items.length();
            JSONArray found = new JSONArray(), part = new JSONArray();
            List<String> done = new ArrayList<>();
            for (int i = 0; i < size; i++) {
                JSONObject it = items.getJSONObject(i), d = new JSONObject();
                try {
                    d.put("day", candles(it, 1440));
                    // tickers from the whole list bring their all-time high along, so they need no weekly prices
                    d.put("week", it.optInt("scan") == 1 ? new JSONArray() : candles(it, 10080));
                    data.put(d);
                    part.put(it);
                    done.add(key(it));
                    read++;
                } catch (IOException | JSONException x) {
                    // no connection: stop early and try again at the next look
                    if (++failed >= 4 && read == 0) size = i + 1;
                }
                if (part.length() > 0 && (part.length() == BATCH || i == size - 1)) {
                    JSONObject some = new JSONObject(config).put("items", part);
                    some.remove("alerts");
                    add(found, run(c, "JSON.stringify(bgCheck(" + some + "," + data + "," + now + "," + test + "))"));
                    part = new JSONArray();
                    data = new JSONArray();
                }
            }
            if (trades.length() > 0 || alerts.length() > 0)
                add(found, run(c, "JSON.stringify(tradeCheck(" + config + "," + open + "," + now + "," + test + ").concat(alertCheck(" + alerts + "," + near + ")))"));
            int sent = test ? tell(c, scanTest(found, read, items.length())) : tell(c, found);
            SharedPreferences.Editor e = p.edit().putString("status", "Last background check: "
                    + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(new Date(now))
                    + (test ? " (test)" : sent == 0 ? ", nothing new" : ", " + sent + " sent")
                    + (read + failed > 0 ? ". Read " + read + " of " + items.length() + " tickers." : ".")
                    + (missed > 0 ? " " + missed + " open trade" + (missed == 1 ? "" : "s") + " could not be read." : ""));
            if (daily && !test) {
                got.addAll(done);
                e.putLong("gotDay", day).putStringSet("got", got);
            }
            e.apply();
            // tickers that could not be read are tried again at the next look
            return Result.success();
        } catch (Exception x) {
            p.edit().putString("status", "The last background check could not finish (" + x.getMessage() + "). It will try again.").apply();
            return getRunAttemptCount() < 5 ? Result.retry() : Result.failure();
        }
    }

    private static String key(JSONObject item) {
        return item.optString("id") + (item.optInt("scan") == 1 ? "" : "+");
    }

    private static void add(JSONArray to, String json) throws JSONException {
        JSONArray a = new JSONArray(json);
        for (int i = 0; i < a.length(); i++) to.put(a.getJSONObject(i));
    }

    /** Send what has not been sent yet. Four or more trading signals at once become one message. */
    private static int tell(Context c, JSONArray found) throws JSONException {
        List<JSONObject> fresh = new ArrayList<>();
        StringBuilder lines = new StringBuilder();
        int signals = 0;
        for (int i = 0; i < found.length(); i++) {
            JSONObject f = found.getJSONObject(i);
            if (!Notes.once(c, f.getString("key"))) continue;
            fresh.add(f);
            if (f.optInt("g") == 1) {
                signals++;
                lines.append(lines.length() > 0 ? "\n" : "").append(f.optString("line"));
            }
        }
        int sent = 0;
        for (JSONObject f : fresh) {
            if (signals >= 4 && f.optInt("g") == 1) continue;
            Notes.show(c, f.getString("title"), f.getString("text"), f.optString("open"));
            sent++;
        }
        if (signals >= 4) {
            Notes.show(c, signals + " trading signals", lines.toString(), "signals");
            sent++;
        }
        return sent;
    }

    /** The test reads every ticker for real, then answers in one message. */
    private static JSONArray scanTest(JSONArray found, int read, int all) throws JSONException {
        JSONArray out = new JSONArray();
        StringBuilder hit = new StringBuilder();
        int scanned = 0, open = 0;
        for (int i = 0; i < found.length(); i++) {
            JSONObject f = found.getJSONObject(i);
            if (f.optInt("scan") != 1) {
                out.put(f);
                continue;
            }
            scanned++;
            open += f.optInt("open");
            if (f.optInt("hit") == 1) hit.append(hit.length() > 0 ? ", " : "").append(f.optString("name"));
        }
        if (scanned > 0 || all > 0)
            out.put(new JSONObject().put("key", "scantest" + System.currentTimeMillis()).put("open", "signals").put("title", "Ticker check works")
                    .put("text", "Read " + read + " of " + all + " tickers. Buy signals at the last daily close: " + (hit.length() > 0 ? hit : "none")
                            + ". Strategy is in a buy on " + open + "."));
        return out;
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
            Thread.sleep(450);
        }
    }

    private static JSONArray candles(JSONObject item, int minutes) throws Exception {
        String src = item.optString("src", "kr");
        if (!"kr".equals(src)) {
            String base = "bf".equals(src) ? "https://fapi.binance.com/fapi/v1/klines" : "https://data-api.binance.vision/api/v3/klines";
            return new JSONArray(fetch(base + "?symbol=" + URLEncoder.encode(item.getString("pair"), "UTF-8")
                    + "&interval=" + (minutes == 15 ? "15m" : minutes == 60 ? "1h" : minutes == 1440 ? "1d" : "1w") + "&limit=720"));
        }
        String u = "https://api.kraken.com/0/public/OHLC?interval=" + minutes + "&pair=" + URLEncoder.encode(item.getString("pair"), "UTF-8")
                + (item.optInt("tok") == 1 ? "&asset_class=tokenized_asset" : "");
        JSONObject r = new JSONObject(fetch(u));
        if (r.getJSONArray("error").toString().contains("Too many")) {
            Thread.sleep(4000);
            r = new JSONObject(fetch(u));
        }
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
