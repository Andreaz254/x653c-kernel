package os.makeli.console;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.concurrent.TimeUnit;

/** Switches the USB port between OTG and PC, for the side panel (os/users). Needs root. */
public final class OtgProvider extends ContentProvider {
    private static final String FILE = "/sys/module/usb20_host/parameters/host_mode";

    @Override public Bundle call(String what, String arg, Bundle extras) {
        int uid = Binder.getCallingUid();
        if (uid != Process.SYSTEM_UID && uid != Process.myUid()) throw new SecurityException("system only");
        String set = "on".equals(what) ? "echo Y > " + FILE + "; " : "off".equals(what) ? "echo N > " + FILE + "; " : "";
        Bundle b = new Bundle();
        java.lang.Process p = null;
        try {
            p = new ProcessBuilder("su", "-c", set + "cat " + FILE).redirectErrorStream(true).start();
            p.getOutputStream().close();
            String s = new BufferedReader(new InputStreamReader(p.getInputStream())).readLine();
            boolean done = p.waitFor(5, TimeUnit.SECONDS) && p.exitValue() == 0;
            b.putBoolean("ok", done && s != null && s.matches("[YN]"));
            b.putBoolean("on", "Y".equals(s));
        } catch (Exception e) {
            android.util.Log.w("Makeli", "otg: " + e);
        } finally {
            if (p != null) p.destroy();
        }
        return b;
    }

    @Override public boolean onCreate() { return true; }
    @Override public Cursor query(Uri u, String[] a, String b, String[] c, String d) { return null; }
    @Override public String getType(Uri u) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
