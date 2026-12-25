import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Method;

/**
 * Removes the screen lock with Android's own LockPatternUtils.clearLock(), for
 * phones where Settings refuses the right pattern because the second gatekeeper
 * check (the synthetic password's) fails. Android still checks the pattern.
 * Run as uid 1000 with app_process. Reads the pattern from stdin.
 */
public class RemoveLock {
    public static void main(String[] a) throws Exception {
        android.os.Looper.prepareMainLooper();
        Object at = Class.forName("android.app.ActivityThread").getMethod("systemMain").invoke(null);
        Object ctx = at.getClass().getMethod("getSystemContext").invoke(at);
        Class<?> c = Class.forName("com.android.internal.widget.LockPatternUtils");
        Object u = c.getConstructor(android.content.Context.class).newInstance(ctx);
        Method secure = c.getMethod("isSecure", int.class);
        if (a.length > 0 && a[0].equals("check")) {
            for (Method m : c.getDeclaredMethods())
                if (m.getName().matches("clearLock|updateEncryptionPassword|setCredentialRequiredToDecrypt")) System.out.println(m);
            System.out.println("lock set: " + secure.invoke(u, 0));
            System.exit(0);
        }
        String p = new BufferedReader(new InputStreamReader(System.in)).readLine();
        if (p == null || !p.matches("[1-9]{4,9}")) { System.out.println("A pattern is 4 to 9 digits, 1 to 9."); System.exit(2); }
        try {
            c.getMethod("clearLock", String.class, int.class).invoke(u, p, 0);
        } catch (java.lang.reflect.InvocationTargetException e) {
            System.out.println("Android refused: " + e.getCause());
            System.exit(1);
        }
        Thread.sleep(4000); // the disk password is changed in the background
        boolean still = (Boolean) secure.invoke(u, 0);
        System.out.println(still ? "The lock is still set (wrong pattern?)." : "Screen lock removed.");
        System.exit(still ? 1 : 0);
    }
}
