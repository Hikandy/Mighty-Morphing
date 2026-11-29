package app.mightymorphing.extension.joey;

import android.view.ViewGroup;
import java.lang.ref.WeakReference;
import java.util.WeakHashMap;

public final class SidebarPreload {
    private static final WeakHashMap<ViewGroup, WeakReference<Object>> ACTIVE_OWNER =
        new WeakHashMap<>();

    private SidebarPreload() {}

    public static synchronized boolean isCurrent(ViewGroup container, Object controller) {
        if (container == null || controller == null) {
            return false;
        }
        WeakReference<Object> ref = ACTIVE_OWNER.get(container);
        return ref != null && ref.get() == controller;
    }

    public static synchronized void setCurrent(ViewGroup container, Object controller) {
        if (container == null) {
            return;
        }
        if (controller == null) {
            ACTIVE_OWNER.remove(container);
        } else {
            ACTIVE_OWNER.put(container, new WeakReference<>(controller));
        }
    }

    public static synchronized void clearIfCurrent(ViewGroup container, Object controller) {
        if (container == null || controller == null) {
            return;
        }
        WeakReference<Object> ref = ACTIVE_OWNER.get(container);
        if (ref != null && ref.get() == controller) {
            ACTIVE_OWNER.remove(container);
        }
    }
}
