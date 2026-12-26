package de.robv.android.xposed;
public final class XposedBridge {
    public static void log(String s) {}
    public static void log(Throwable t) {}
    public static Object invokeOriginalMethod(java.lang.reflect.Member m, Object o, Object[] a) throws java.lang.reflect.InvocationTargetException { return null; }
    public static java.util.Set<XC_MethodHook.Unhook> hookAllMethods(Class<?> c, String m, XC_MethodHook h) { return null; }
    public static java.util.Set<XC_MethodHook.Unhook> hookAllConstructors(Class<?> c, XC_MethodHook h) { return null; }
}
