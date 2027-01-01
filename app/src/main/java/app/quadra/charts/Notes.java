package app.quadra.charts;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import androidx.core.app.NotificationCompat;

import java.util.HashSet;
import java.util.Set;

/** Phone notifications, and a record of which signals were already sent. */
final class Notes {
    private static final String CHANNEL = "alerts";

    private Notes() { }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("strategy", Context.MODE_PRIVATE);
    }

    static void show(Context c, String title, String text) {
        NotificationManager m = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26)
            m.createNotificationChannel(new NotificationChannel(CHANNEL, "Price alerts", NotificationManager.IMPORTANCE_HIGH));
        PendingIntent open = PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        m.notify((title + text).hashCode(), new NotificationCompat.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_alert).setContentTitle(title).setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                .setPriority(NotificationCompat.PRIORITY_HIGH).setAutoCancel(true).setContentIntent(open).build());
    }

    /** True the first time a signal is seen, so the app and the background check never both send it. */
    static synchronized boolean once(Context c, String key) {
        SharedPreferences p = prefs(c);
        Set<String> sent = new HashSet<>(p.getStringSet("sent", new HashSet<>()));
        if (!sent.add(key)) return false;
        if (sent.size() > 600) { sent.clear(); sent.add(key); }
        p.edit().putStringSet("sent", sent).commit();
        return true;
    }
}
