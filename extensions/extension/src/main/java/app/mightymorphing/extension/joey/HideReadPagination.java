package app.mightymorphing.extension.joey;

import android.os.Handler;
import android.os.Looper;

import java.lang.reflect.Method;

/**
 * Triggers next-page loading (or empty state) when "Temporary hide read" or "Hide read"
 * removes all (or nearly all) posts from Joey's feed collection ({@code x8.j} / {@code x8.b}).
 *
 * <p>In {@code x8.i.getItemCount()}, an empty collection drops the item count from {@code 2}
 * (last post + loading footer) to {@code 0}, removing the footer that normally triggers
 * {@code x8.b.i(false)} and preventing scrolling. When the collection shrinks to {@code 0},
 * we sync the adapter with {@code s()}, then call {@code i(false)} before {@code A()}
 * (calling {@code A()} first sets {@code g = true} and makes {@code i(false)} return early).
 */
public final class HideReadPagination {
    private static final int LOW_WATERMARK = 3;

    private static final ThreadLocal<State> ACTIVE = new ThreadLocal<>();
    private static volatile Methods cached;

    private HideReadPagination() {
    }

    public static void beforeHideRead(Object collection) {
        if (collection == null) {
            ACTIVE.remove();
            return;
        }
        try {
            Methods m = methods(collection);
            if (m == null) {
                ACTIVE.remove();
                return;
            }
            int beforeSize = getInt(m.size, collection);
            if (beforeSize > 0) {
                ACTIVE.set(new State(collection, beforeSize));
            } else {
                ACTIVE.remove();
            }
        } catch (Throwable ignored) {
            ACTIVE.remove();
        }
    }

    public static void afterHideRead(final Object collection) {
        State state = ACTIVE.get();
        ACTIVE.remove();
        if (state == null || state.collection != collection) {
            return;
        }
        try {
            Methods m = methods(collection);
            if (m == null) {
                return;
            }
            int afterSize = getInt(m.size, collection);
            if (afterSize >= state.beforeSize) {
                return;
            }
            runOnMain(new Runnable() {
                @Override
                public void run() {
                    onAfterHideReadMain(collection);
                }
            });
        } catch (Throwable ignored) {
        }
    }

    private static void onAfterHideReadMain(Object collection) {
        try {
            Methods m = methods(collection);
            if (m == null) {
                return;
            }
            int currentSize = getInt(m.size, collection);
            if (currentSize == 0) {
                m.notifyReset.invoke(collection);
                boolean hasMore = getBool(m.hasMore, collection);
                boolean hasError = getBool(m.hasError, collection);
                boolean isLoading = getBool(m.isLoading, collection);
                boolean isDestroyed = getBool(m.isDestroyed, collection);
                if (hasMore && !hasError && !isLoading && !isDestroyed) {
                    m.load.invoke(collection, Boolean.FALSE);
                    if (getBool(m.isLoading, collection)) {
                        m.showSpinner.invoke(collection);
                    }
                } else if (!hasMore && !hasError && !isLoading && !isDestroyed) {
                    m.finishLoad.invoke(collection, Boolean.TRUE);
                }
            } else if (currentSize <= LOW_WATERMARK) {
                boolean hasMore = getBool(m.hasMore, collection);
                boolean hasError = getBool(m.hasError, collection);
                boolean isLoading = getBool(m.isLoading, collection);
                boolean isDestroyed = getBool(m.isDestroyed, collection);
                if (hasMore && !hasError && !isLoading && !isDestroyed) {
                    m.load.invoke(collection, Boolean.FALSE);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void runOnMain(Runnable runnable) {
        Looper main = Looper.getMainLooper();
        if (main == null || main == Looper.myLooper()) {
            runnable.run();
        } else {
            new Handler(main).post(runnable);
        }
    }

    private static int getInt(Method method, Object target) throws Exception {
        return ((Number) method.invoke(target)).intValue();
    }

    private static boolean getBool(Method method, Object target) throws Exception {
        return Boolean.TRUE.equals(method.invoke(target));
    }

    private static Methods methods(Object collection) {
        Methods m = cached;
        if (m != null && m.base.isInstance(collection)) {
            return m;
        }
        Class<?> cls = collection.getClass();
        Method size = findMethod(cls, "K");
        Method hasMore = findMethod(cls, "m");
        Method hasError = findMethod(cls, "l");
        Method isLoading = findMethod(cls, "p");
        Method isDestroyed = findMethod(cls, "k");
        Method notifyReset = findMethod(cls, "s");
        Method load = findMethod(cls, "i", boolean.class);
        Method showSpinner = findMethod(cls, "A");
        Method finishLoad = findMethod(cls, "t", boolean.class);
        if (size == null || hasMore == null || hasError == null || isLoading == null
                || isDestroyed == null || notifyReset == null || load == null
                || showSpinner == null || finishLoad == null) {
            return null;
        }
        m = new Methods(
                size.getDeclaringClass(),
                size,
                hasMore,
                hasError,
                isLoading,
                isDestroyed,
                notifyReset,
                load,
                showSpinner,
                finishLoad
        );
        cached = m;
        return m;
    }

    private static Method findMethod(Class<?> cls, String name, Class<?>... params) {
        Class<?> current = cls;
        while (current != null && current != Object.class) {
            try {
                Method method = current.getDeclaredMethod(name, params);
                method.setAccessible(true);
                return method;
            } catch (NoSuchMethodException ignored) {
                current = current.getSuperclass();
            }
        }
        return null;
    }

    private static final class State {
        final Object collection;
        final int beforeSize;

        State(Object collection, int beforeSize) {
            this.collection = collection;
            this.beforeSize = beforeSize;
        }
    }

    private static final class Methods {
        final Class<?> base;
        final Method size;
        final Method hasMore;
        final Method hasError;
        final Method isLoading;
        final Method isDestroyed;
        final Method notifyReset;
        final Method load;
        final Method showSpinner;
        final Method finishLoad;

        Methods(
                Class<?> base,
                Method size,
                Method hasMore,
                Method hasError,
                Method isLoading,
                Method isDestroyed,
                Method notifyReset,
                Method load,
                Method showSpinner,
                Method finishLoad
        ) {
            this.base = base;
            this.size = size;
            this.hasMore = hasMore;
            this.hasError = hasError;
            this.isLoading = isLoading;
            this.isDestroyed = isDestroyed;
            this.notifyReset = notifyReset;
            this.load = load;
            this.showSpinner = showSpinner;
            this.finishLoad = finishLoad;
        }
    }
}
