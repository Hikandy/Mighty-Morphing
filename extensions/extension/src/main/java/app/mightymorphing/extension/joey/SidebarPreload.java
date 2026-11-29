package app.mightymorphing.extension.joey;

import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

@SuppressWarnings("unused")
public final class SidebarPreload {
    public interface DelayScheduler {
        void postDelayed(Runnable task, long delayMs);

        void removeCallbacks(Runnable task);
    }

    public interface Clock {
        long nanoTime();
    }

    public static final long DEBOUNCE_MS = 350L;
    public static final int MAX_CACHE_ENTRIES = 25;
    public static final long CACHE_TTL_NANOS = 15L * 60L * 1_000_000_000L;

    private static final WeakHashMap<ViewGroup, WeakReference<Object>> ACTIVE_OWNER =
        new WeakHashMap<>();

    private static final WeakHashMap<ViewGroup, PendingTask> PENDING =
        new WeakHashMap<>();

    private static final ThreadLocal<Boolean> IN_DEFERRED_RUN =
        ThreadLocal.withInitial(() -> Boolean.FALSE);

    private static final ConcurrentHashMap<Class<?>, OwnerMethods> METHOD_CACHE =
        new ConcurrentHashMap<>();

    private static final Map<String, CacheEntry> CACHE =
        new LinkedHashMap<String, CacheEntry>(MAX_CACHE_ENTRIES + 1, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, CacheEntry> eldest) {
                return size() > MAX_CACHE_ENTRIES;
            }
        };

    private static volatile DelayScheduler customScheduler;
    private static volatile DelayScheduler defaultScheduler;
    private static volatile Clock clock = System::nanoTime;

    private SidebarPreload() {}

    public static boolean isCurrent(ViewGroup drawer, Object owner) {
        if (drawer == null || owner == null) {
            return false;
        }
        synchronized (ACTIVE_OWNER) {
            WeakReference<Object> current = ACTIVE_OWNER.get(drawer);
            return current != null && current.get() == owner;
        }
    }

    public static void setCurrent(ViewGroup drawer, Object owner) {
        if (drawer == null || owner == null) {
            return;
        }
        synchronized (ACTIVE_OWNER) {
            ACTIVE_OWNER.put(drawer, new WeakReference<>(owner));
        }
    }

    public static void clearIfCurrent(ViewGroup drawer, Object owner) {
        if (drawer == null || owner == null) {
            return;
        }
        synchronized (ACTIVE_OWNER) {
            WeakReference<Object> current = ACTIVE_OWNER.get(drawer);
            if (current != null && current.get() == owner) {
                ACTIVE_OWNER.remove(drawer);
            }
        }
    }

    public static Object getCached(String account, String subreddit) {
        String key = buildCacheKey(account, subreddit);
        if (key == null) {
            return null;
        }
        long now = clock.nanoTime();
        synchronized (CACHE) {
            CacheEntry entry = CACHE.get(key);
            if (entry == null) {
                return null;
            }
            if ((now - entry.cachedAtNanos) >= CACHE_TTL_NANOS) {
                CACHE.remove(key);
                return null;
            }
            return entry.model;
        }
    }

    public static void putCached(String account, String subreddit, Object model) {
        if (model == null) {
            return;
        }
        String key = buildCacheKey(account, subreddit);
        if (key == null) {
            return;
        }
        long now = clock.nanoTime();
        synchronized (CACHE) {
            CACHE.put(key, new CacheEntry(model, now));
        }
    }

    public static void clearCache() {
        synchronized (CACHE) {
            CACHE.clear();
        }
    }

    public static boolean deferIfNeeded(ViewGroup drawer, Object owner, String subreddit) {
        if (drawer == null || owner == null || subreddit == null) {
            return false;
        }
        if (Boolean.TRUE.equals(IN_DEFERRED_RUN.get())) {
            return false;
        }
        PendingTask previous;
        PendingTask next = new PendingTask(drawer, owner, subreddit);
        synchronized (PENDING) {
            previous = PENDING.put(drawer, next);
        }
        DelayScheduler scheduler = getScheduler();
        if (previous != null) {
            previous.cancelled = true;
            scheduler.removeCallbacks(previous);
        }
        scheduler.postDelayed(next, DEBOUNCE_MS);
        return true;
    }

    public static void cancelPending(ViewGroup drawer) {
        if (drawer == null) {
            return;
        }
        PendingTask previous;
        synchronized (PENDING) {
            previous = PENDING.remove(drawer);
        }
        if (previous != null) {
            previous.cancelled = true;
            getScheduler().removeCallbacks(previous);
        }
    }

    public static void cancelPendingFor(ViewGroup drawer, Object owner) {
        if (drawer == null || owner == null) {
            return;
        }
        PendingTask toCancel = null;
        synchronized (PENDING) {
            PendingTask existing = PENDING.get(drawer);
            if (existing != null) {
                Object existingOwner = existing.ownerRef.get();
                if (existingOwner == null || existingOwner == owner) {
                    PENDING.remove(drawer);
                    toCancel = existing;
                }
            }
        }
        if (toCancel != null) {
            toCancel.cancelled = true;
            getScheduler().removeCallbacks(toCancel);
        }
    }

    public static void setTestHooks(DelayScheduler scheduler, Clock customClock) {
        customScheduler = scheduler;
        clock = customClock != null ? customClock : System::nanoTime;
    }

    public static void resetHooks() {
        customScheduler = null;
        clock = System::nanoTime;
    }

    private static DelayScheduler getScheduler() {
        DelayScheduler custom = customScheduler;
        if (custom != null) {
            return custom;
        }
        DelayScheduler cached = defaultScheduler;
        if (cached == null) {
            synchronized (SidebarPreload.class) {
                cached = defaultScheduler;
                if (cached == null) {
                    final Handler handler = new Handler(Looper.getMainLooper());
                    cached = new DelayScheduler() {
                        @Override
                        public void postDelayed(Runnable task, long delayMs) {
                            handler.postDelayed(task, delayMs);
                        }

                        @Override
                        public void removeCallbacks(Runnable task) {
                            handler.removeCallbacks(task);
                        }
                    };
                    defaultScheduler = cached;
                }
            }
        }
        return cached;
    }

    private static String buildCacheKey(String account, String subreddit) {
        if (subreddit == null) {
            return null;
        }
        String normalizedSub = subreddit.trim().toLowerCase(Locale.ROOT);
        if (normalizedSub.isEmpty()
            || "random".equals(normalizedSub)
            || "myrandom".equals(normalizedSub)
            || "randnsfw".equals(normalizedSub)) {
            return null;
        }
        String normalizedAccount = account == null ? "" : account.trim();
        return normalizedAccount + '\u0000' + normalizedSub;
    }

    private static boolean isOwnerVisible(Object owner) {
        OwnerMethods methods = getOwnerMethods(owner.getClass());
        try {
            if (methods.isVisibleMethod != null) {
                Object visible = methods.isVisibleMethod.invoke(owner);
                if (!Boolean.TRUE.equals(visible)) {
                    return false;
                }
            }
            if (methods.isResumedMethod != null) {
                Object resumed = methods.isResumedMethod.invoke(owner);
                if (!Boolean.TRUE.equals(resumed)) {
                    return false;
                }
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void invokeLoadSidebar(Object owner, String subreddit) {
        OwnerMethods methods = getOwnerMethods(owner.getClass());
        if (methods.loadSidebarMethod == null) {
            return;
        }
        try {
            methods.loadSidebarMethod.invoke(owner, subreddit);
        } catch (Throwable ignored) {
            // Avoid crashing the main looper if the fragment was detached concurrently.
        }
    }

    private static OwnerMethods getOwnerMethods(Class<?> cls) {
        OwnerMethods methods = METHOD_CACHE.get(cls);
        if (methods == null) {
            methods = new OwnerMethods(
                findMethod(cls, "Q"),
                findMethod(cls, "isResumed"),
                findMethod(cls, "i0", String.class)
            );
            OwnerMethods existing = METHOD_CACHE.putIfAbsent(cls, methods);
            if (existing != null) {
                methods = existing;
            }
        }
        return methods;
    }

    private static Method findMethod(Class<?> cls, String name, Class<?>... params) {
        for (Class<?> c = cls; c != null; c = c.getSuperclass()) {
            try {
                Method m = c.getDeclaredMethod(name, params);
                m.setAccessible(true);
                return m;
            } catch (NoSuchMethodException ignored) {
                // Search superclass chain.
            }
        }
        return null;
    }

    private static final class CacheEntry {
        final Object model;
        final long cachedAtNanos;

        CacheEntry(Object model, long cachedAtNanos) {
            this.model = model;
            this.cachedAtNanos = cachedAtNanos;
        }
    }

    private static final class OwnerMethods {
        final Method isVisibleMethod;
        final Method isResumedMethod;
        final Method loadSidebarMethod;

        OwnerMethods(Method isVisibleMethod, Method isResumedMethod, Method loadSidebarMethod) {
            this.isVisibleMethod = isVisibleMethod;
            this.isResumedMethod = isResumedMethod;
            this.loadSidebarMethod = loadSidebarMethod;
        }
    }

    private static final class PendingTask implements Runnable {
        final WeakReference<ViewGroup> drawerRef;
        final WeakReference<Object> ownerRef;
        final String subreddit;
        volatile boolean cancelled;

        PendingTask(ViewGroup drawer, Object owner, String subreddit) {
            this.drawerRef = new WeakReference<>(drawer);
            this.ownerRef = new WeakReference<>(owner);
            this.subreddit = subreddit;
        }

        @Override
        public void run() {
            if (cancelled) {
                return;
            }
            ViewGroup drawer = drawerRef.get();
            Object owner = ownerRef.get();
            if (drawer == null || owner == null) {
                return;
            }
            synchronized (PENDING) {
                if (cancelled || PENDING.get(drawer) != this) {
                    return;
                }
                PENDING.remove(drawer);
            }
            if (!isOwnerVisible(owner)) {
                return;
            }
            IN_DEFERRED_RUN.set(Boolean.TRUE);
            try {
                invokeLoadSidebar(owner, subreddit);
            } finally {
                IN_DEFERRED_RUN.set(Boolean.FALSE);
            }
        }
    }
}
