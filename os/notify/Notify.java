import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.os.Looper;

/** Posts a notification from adb: app_process -Djava.class.path=/data/local/tmp/notify.jar / Notify id title text */
public class Notify {
    public static void main(String[] a) throws Exception {
        Looper.prepareMainLooper();
        Object at = Class.forName("android.app.ActivityThread").getMethod("systemMain").invoke(null);
        Context sys = (Context) at.getClass().getMethod("getSystemContext").invoke(at);
        Context c = sys.createPackageContext("com.android.shell", 0);
        NotificationManager m = c.getSystemService(NotificationManager.class);
        m.createNotificationChannel(new NotificationChannel("makeli", "MAKELI", NotificationManager.IMPORTANCE_HIGH));
        m.notify(Integer.parseInt(a[0]), new Notification.Builder(c, "makeli").setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(a[1]).setContentText(a[2]).setStyle(new Notification.BigTextStyle().bigText(a[2])).setAutoCancel(true).build());
        System.out.println("posted");
        System.exit(0);
    }
}
