package de.robv.android.xposed;
public final class XposedHelpers {
    public static XC_MethodHook.Unhook findAndHookMethod(String c, ClassLoader l, String m, Object... a) { return null; }
    public static Object callMethod(Object o, String m, Object... a) { return null; }
    public static Object callMethod(Object o, String m, Class<?>[] types, Object... a) { return null; }
    public static Object getObjectField(Object o, String f) { return null; }
    public static int getIntField(Object o, String f) { return 0; }
    public static void setIntField(Object o, String f, int v) {}
    public static Class<?> findClass(String c, ClassLoader l) { return null; }
    public static Object callStaticMethod(Class<?> c, String m, Object... a) { return null; }
    public static Object getSurroundingThis(Object o) { return null; }
}
