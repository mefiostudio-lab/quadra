package app.quadra.charts;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Instrumentation;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.os.Build;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.Until;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkInfo;
import androidx.work.WorkManager;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.TimeUnit;

/** Runs on a real or virtual phone with live prices: the closed app reads every ticker and its notifications arrive. */
@RunWith(AndroidJUnit4.class)
public class PhoneTest {
    private final Instrumentation in = InstrumentationRegistry.getInstrumentation();
    private final Context c = in.getTargetContext();
    private final UiDevice ui = UiDevice.getInstance(in);

    private static void say(String s) {
        Log.i("QTEST", s);
    }

    private void shot(String name) throws Exception {
        Bitmap b = in.getUiAutomation().takeScreenshot();
        if (b == null) return;
        try (FileOutputStream o = new FileOutputStream(new File(c.getExternalFilesDir(null), name + ".png"))) {
            b.compress(Bitmap.CompressFormat.PNG, 90, o);
        }
    }

    private StatusBarNotification find(String title, int seconds) throws Exception {
        NotificationManager m = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        for (int i = 0; i < seconds; i++) {
            for (StatusBarNotification n : m.getActiveNotifications())
                if (String.valueOf(n.getNotification().extras.getCharSequence("android.title")).contains(title)) return n;
            Thread.sleep(1000);
        }
        return null;
    }

    private void tap(String title) throws Exception {
        find(title, 5);
        ui.openNotification();
        androidx.test.uiautomator.UiObject2 o = ui.wait(Until.findObject(By.textContains(title)), 10000);
        say("found in the shade: " + (o != null));
        if (o != null) o.click();
    }

    private static String text(StatusBarNotification n) {
        return n.getNotification().extras.getCharSequence("android.title") + " / " + n.getNotification().extras.getCharSequence("android.text");
    }

    private void check() throws Exception {
        OneTimeWorkRequest r = new OneTimeWorkRequest.Builder(StrategyWorker.class).build();
        WorkManager w = WorkManager.getInstance(c);
        w.enqueue(r).getResult().get(20, TimeUnit.SECONDS);
        for (int i = 0; i < 240; i++) {
            WorkInfo.State s = w.getWorkInfoById(r.getId()).get(20, TimeUnit.SECONDS).getState();
            if (s.isFinished()) {
                say("check ended " + s);
                return;
            }
            Thread.sleep(1000);
        }
        throw new AssertionError("the check did not finish");
    }

    @Test
    public void closedAppNotifies() throws Exception {
        if (Build.VERSION.SDK_INT >= 33)
            in.getUiAutomation().grantRuntimePermission(c.getPackageName(), android.Manifest.permission.POST_NOTIFICATIONS);
        SharedPreferences p = Notes.prefs(c);
        c.startActivity(new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        for (int i = 0; i < 60 && p.getString("config", "").isEmpty(); i++) Thread.sleep(1000);
        JSONObject cfg = new JSONObject(p.getString("config", "{}"));
        say("tickers handed to the background check: " + cfg.getJSONArray("items").length());
        assertTrue(cfg.getJSONArray("items").length() > 30);
        Thread.sleep(4000);
        // close the first-run welcome
        androidx.test.uiautomator.UiObject2 start = ui.wait(Until.findObject(By.textContains("Start charting")), 15000);
        if (start != null) start.click();
        Thread.sleep(1500);
        shot("1-open");
        ui.pressHome();
        Thread.sleep(1500);

        StrategyWorker.test(c);
        StatusBarNotification t = find("Ticker check works", 240);
        say("status: " + p.getString("status", ""));
        assertNotNull("no test notification", t);
        say("TEST NOTE: " + text(t));

        // a stop far above the price and an alert just under it must both be reported, and signals of the last two closes may come too
        long now = System.currentTimeMillis();
        JSONObject btc = new JSONObject().put("id", "K:BTC/USD").put("n", "Bitcoin").put("s", "BTCUSD").put("src", "kr").put("pair", "XBTUSD").put("tok", 0);
        cfg.put("quiet", 0).put("scanSince", 0);
        cfg.put("trades", new JSONArray().put(new JSONObject(btc.toString()).put("sl", 10).put("tr", 0).put("vx", 1).put("e", 50000).put("amt", 500).put("ccy", "$").put("lev", 1)
                .put("t", now - 3 * 86400000L).put("s", now - 3 * 86400000L).put("stop", 9999999).put("cost", new JSONObject().put("fee", 0.008))));
        cfg.put("alerts", new JSONArray().put(new JSONObject(btc.toString()).put("id", "a1").put("set", now - 7200000L).put("side", -1).put("p", 100)));
        p.edit().putString("config", cfg.toString()).remove("gotDay").apply();
        check();
        say("status: " + p.getString("status", ""));
        StatusBarNotification stop = find("your stop was touched", 5), alert = find("Quadra alert", 5);
        NotificationManager m = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        for (StatusBarNotification n : m.getActiveNotifications()) say("NOTE: " + text(n).replace('\n', ';'));
        assertNotNull("stop", stop);
        assertNotNull("alert", alert);
        ui.openNotification();
        Thread.sleep(2500);
        shot("2-notifications");
        ui.pressBack();

        // the same things are not sent twice
        m.cancelAll();
        p.edit().remove("gotDay").apply();
        check();
        int again = m.getActiveNotifications().length;
        say("sent again: " + again);
        assertTrue(again == 0);

        // tapping opens the right screen
        Notes.show(c, "4 trading signals", "test", "signals");
        tap("4 trading signals");
        boolean seen = ui.wait(Until.hasObject(By.textContains("any of my tickers")), 25000);
        say("scan finished on screen: " + ui.wait(Until.hasObject(By.textContains("tickers checked at")), 120000));
        shot("3-signals");
        say("tap opened the Signals screen: " + seen);
        Notes.show(c, "SOLUSD: buy signal", "test", "K:SOL/USD");
        ui.pressHome();
        tap("SOLUSD: buy signal");
        say("tap opened Solana: " + ui.wait(Until.hasObject(By.textContains("Solana, daily")), 30000));
        shot("4-solana");
        m.cancelAll();
        JSONArray all = new JSONArray();
        for (int i = 0, ready = 0; i < 48 && ready < 30; i++) {
            Thread.sleep(5000);
            all = new JSONObject(p.getString("config", "{}")).getJSONArray("items");
            ready = 0;
            for (int k = 0; k < all.length(); k++) if (!all.getJSONObject(k).isNull("rec")) ready++;
        }
        for (int k = 0; k < all.length(); k++) say("REC " + all.getJSONObject(k).getString("s") + " " + all.getJSONObject(k).opt("rec"));
        Notes.show(c, "5 trading signals", "test", "signals");
        ui.pressHome();
        tap("5 trading signals");
        Thread.sleep(6000);
        ui.swipe(ui.getDisplayWidth() / 2, ui.getDisplayHeight() * 9 / 10, ui.getDisplayWidth() / 2, ui.getDisplayHeight() / 2, 20);
        Thread.sleep(1500);
        shot("5-records");
        m.cancelAll();
        ui.pressHome();
        // leave a clean slate for the killed-app step
        p.edit().putString("config", cfg.toString()).remove("gotDay").remove("sent").remove("status").commit();
        assertFalse(p.contains("status"));
        for (WorkInfo i : WorkManager.getInstance(c).getWorkInfosForUniqueWork("strategy").get(20, TimeUnit.SECONDS))
            say("regular check: " + i.getState() + ", next in " + (i.getNextScheduleTimeMillis() - System.currentTimeMillis()) / 60000 + " minutes");
    }
}
