package app.mightymorphing.extension.joey;

import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Unbinds FileDownloader's background `:filedownloader` process once all downloads finish.
 */
@SuppressWarnings("unused")
public final class BatteryCleanup {
    private static final Object LOCK = new Object();

    private BatteryCleanup() {
    }

    /** Called right before Joey's DownloadService stops itself while idle. */
    public static void releaseFileDownloader() {
        synchronized (LOCK) {
            try {
                Class<?> listCls = Class.forName("y3.h");
                Object list = invokeZeroArg(listCls, null, "g");
                int activeCount = 0;
                if (list != null) {
                    Object count = invokeZeroArg(listCls, list, "k");
                    if (count instanceof Integer) activeCount = (Integer) count;
                }
                if (activeCount > 0) return;

                Class<?> proxyCls = Class.forName("y3.o");
                Object proxy = invokeZeroArg(proxyCls, null, "d");
                if (proxy == null) return;
                Object guard = readField(proxyCls, proxy, "a");
                releaseFileDownloader(activeCount, guard);
            } catch (Throwable ignored) {
            }
        }
    }

    static void releaseFileDownloader(int activeCount, Object guard) {
        synchronized (LOCK) {
            try {
                if (activeCount > 0 || !(guard instanceof ServiceConnection)) return;
                Class<?> guardBase = findClass(guard.getClass(), "h4.a");
                if (guardBase == null) return;

                Object pending = readField(guardBase, guard, "f");
                if (pending instanceof Collection && !((Collection<?>) pending).isEmpty()) return;

                Object contextsObj = readField(guardBase, guard, "e");
                if (!(contextsObj instanceof List)) return;
                List<?> contexts = (List<?>) contextsObj;
                if (contexts.isEmpty()) return;

                List<Context> bound = new ArrayList<>(contexts.size());
                for (int i = 0; i < contexts.size(); i++) {
                    Object item = contexts.get(i);
                    if (item instanceof Context) bound.add((Context) item);
                }
                contexts.clear();
                if (bound.isEmpty()) return;

                Object sc = readField(guardBase, guard, "c");
                Class<?> serviceClass = sc instanceof Class ? (Class<?>) sc : null;

                Method release = guardBase.getDeclaredMethod("g", boolean.class);
                release.setAccessible(true);
                release.invoke(guard, Boolean.FALSE);

                ServiceConnection conn = (ServiceConnection) guard;
                for (int i = 0; i < bound.size(); i++) {
                    Context ctx = bound.get(i);
                    try {
                        ctx.unbindService(conn);
                    } catch (Throwable ignored) {
                    }
                    if (serviceClass != null) {
                        try {
                            ctx.stopService(new Intent(ctx, serviceClass));
                        } catch (Throwable ignored) {
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private static Class<?> findClass(Class<?> type, String name) {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            if (name.equals(c.getName())) return c;
        }
        return null;
    }

    private static Object invokeZeroArg(Class<?> cls, Object target, String name) throws Exception {
        Method m = cls.getDeclaredMethod(name);
        m.setAccessible(true);
        return m.invoke(target);
    }

    private static Object readField(Class<?> cls, Object target, String name) throws Exception {
        Field f = cls.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(target);
    }
}
