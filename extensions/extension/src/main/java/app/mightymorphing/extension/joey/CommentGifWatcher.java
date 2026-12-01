package app.mightymorphing.extension.joey;

import android.graphics.Rect;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;

/**
 * Keeps inline comment GIFs synced with on-screen visibility across RecyclerView scrolling,
 * RenderNode display-list caching, and ViewHolder detach/reattach cycles without retaining
 * views or leaving idle draw-tree listeners active once a visible frame actually draws.
 */
final class CommentGifWatcher implements View.OnAttachStateChangeListener,
        View.OnLayoutChangeListener, ViewTreeObserver.OnPreDrawListener {

    interface AnimatedSpan {
        boolean isActiveAnimatedOn(TextView tv);

        boolean needsVisibilityWatch();

        boolean isAwaitingDraw();

        boolean resumeFromVisibility(TextView tv);

        void pauseOffscreen();

        void stopForRecycle();
    }

    private static final WeakHashMap<TextView, CommentGifWatcher> WATCHERS = new WeakHashMap<>();

    private final WeakReference<TextView> viewRef;
    private final List<AnimatedSpan> spans = new ArrayList<>(2);
    private final Rect visibleRect = new Rect();
    private WeakReference<ViewTreeObserver> observerRef;
    private boolean layoutListening;
    private boolean preDrawListening;
    private boolean disposed;
    private boolean hasLastVis;
    private int lastVisLeft;
    private int lastVisTop;
    private int lastVisRight;
    private int lastVisBottom;

    private CommentGifWatcher(TextView tv) {
        this.viewRef = new WeakReference<>(tv);
        tv.addOnAttachStateChangeListener(this);
    }

    static boolean isVisibleOnScreen(TextView tv, Rect scratch) {
        return tv != null
                && tv.isAttachedToWindow()
                && tv.getWindowVisibility() == View.VISIBLE
                && tv.isShown()
                && tv.getGlobalVisibleRect(scratch);
    }

    static void clear(TextView tv) {
        if (tv == null) return;
        CommentGifWatcher existing = WATCHERS.remove(tv);
        if (existing != null) existing.dispose(tv);
    }

    static void watch(TextView tv, AnimatedSpan span) {
        if (tv == null || span == null) return;
        getOrCreate(tv).add(tv, span);
    }

    static void onPaused(TextView tv, AnimatedSpan span) {
        if (tv == null || span == null) return;
        getOrCreate(tv).onSpanPaused(tv, span);
    }

    static void onDrawn(TextView tv) {
        if (tv == null) return;
        CommentGifWatcher existing = WATCHERS.get(tv);
        if (existing != null) existing.onSpanDrawn(tv);
    }

    private static CommentGifWatcher getOrCreate(TextView tv) {
        CommentGifWatcher watcher = WATCHERS.get(tv);
        if (watcher == null || watcher.disposed) {
            watcher = new CommentGifWatcher(tv);
            WATCHERS.put(tv, watcher);
        }
        return watcher;
    }

    private void add(TextView tv, AnimatedSpan span) {
        if (disposed) return;
        if (!spans.contains(span)) spans.add(span);
        if (needsWatch()) {
            hasLastVis = false;
            if (tv.isAttachedToWindow()) armListeners(tv);
        }
    }

    private void onSpanPaused(TextView tv, AnimatedSpan span) {
        if (disposed) return;
        if (!spans.contains(span)) spans.add(span);
        hasLastVis = false;
        if (tv.isAttachedToWindow()) armListeners(tv);
    }

    private void onSpanDrawn(TextView tv) {
        if (disposed || needsWatch()) return;
        disarmListeners(tv);
    }

    private boolean needsWatch() {
        for (int i = 0; i < spans.size(); i++) {
            if (spans.get(i).needsVisibilityWatch()) return true;
        }
        return false;
    }

    private void dispose(TextView tv) {
        if (disposed) return;
        disposed = true;
        disarmListeners(tv);
        TextView target = tv != null ? tv : viewRef.get();
        if (target != null) target.removeOnAttachStateChangeListener(this);
        for (int i = 0; i < spans.size(); i++) {
            spans.get(i).stopForRecycle();
        }
        spans.clear();
    }

    private void armListeners(TextView tv) {
        if (tv == null || disposed) return;
        if (!layoutListening) {
            tv.addOnLayoutChangeListener(this);
            layoutListening = true;
        }
        if (preDrawListening) {
            ViewTreeObserver registered = observerRef != null ? observerRef.get() : null;
            if (registered == null || !registered.isAlive()) {
                preDrawListening = false;
                observerRef = null;
            }
        }
        if (!preDrawListening) {
            ViewTreeObserver vto = tv.getViewTreeObserver();
            if (vto != null && vto.isAlive()) {
                vto.addOnPreDrawListener(this);
                observerRef = new WeakReference<>(vto);
                preDrawListening = true;
            }
        }
    }

    private void disarmListeners(TextView tv) {
        hasLastVis = false;
        TextView target = tv != null ? tv : viewRef.get();
        if (layoutListening) {
            if (target != null) target.removeOnLayoutChangeListener(this);
            layoutListening = false;
        }
        if (preDrawListening) {
            ViewTreeObserver registered = observerRef != null ? observerRef.get() : null;
            if (registered != null && registered.isAlive()) {
                registered.removeOnPreDrawListener(this);
            } else if (target != null) {
                ViewTreeObserver vto = target.getViewTreeObserver();
                if (vto != null && vto.isAlive()) vto.removeOnPreDrawListener(this);
            }
            observerRef = null;
            preDrawListening = false;
        }
    }

    private void syncPlayback(TextView tv) {
        if (disposed || tv == null) return;
        for (int i = spans.size() - 1; i >= 0; i--) {
            AnimatedSpan span = spans.get(i);
            if (!span.isActiveAnimatedOn(tv)) {
                spans.remove(i);
                span.stopForRecycle();
            }
        }
        if (spans.isEmpty()) {
            WATCHERS.remove(tv);
            dispose(tv);
            return;
        }
        if (!isVisibleOnScreen(tv, visibleRect)) {
            hasLastVis = false;
            for (int i = 0; i < spans.size(); i++) {
                spans.get(i).pauseOffscreen();
            }
            if (tv.isAttachedToWindow()) armListeners(tv);
            else disarmListeners(tv);
            return;
        }

        boolean visChanged = !hasLastVis
                || lastVisLeft != visibleRect.left
                || lastVisTop != visibleRect.top
                || lastVisRight != visibleRect.right
                || lastVisBottom != visibleRect.bottom;

        boolean resumedAny = false;
        boolean anyAwaitingDraw = false;
        for (int i = 0; i < spans.size(); i++) {
            AnimatedSpan span = spans.get(i);
            if (span.resumeFromVisibility(tv)) resumedAny = true;
            if (span.isAwaitingDraw()) anyAwaitingDraw = true;
        }

        if (resumedAny || (anyAwaitingDraw && visChanged)) {
            hasLastVis = true;
            lastVisLeft = visibleRect.left;
            lastVisTop = visibleRect.top;
            lastVisRight = visibleRect.right;
            lastVisBottom = visibleRect.bottom;
            tv.invalidate();
        }

        if (!needsWatch()) disarmListeners(tv);
        else if (tv.isAttachedToWindow()) armListeners(tv);
    }

    @Override
    public void onViewAttachedToWindow(View v) {
        if (disposed || !(v instanceof TextView)) return;
        hasLastVis = false;
        syncPlayback((TextView) v);
    }

    @Override
    public void onViewDetachedFromWindow(View v) {
        if (disposed) return;
        TextView tv = v instanceof TextView ? (TextView) v : viewRef.get();
        disarmListeners(tv);
        for (int i = 0; i < spans.size(); i++) {
            spans.get(i).pauseOffscreen();
        }
    }

    @Override
    public void onLayoutChange(View v, int left, int top, int right, int bottom,
            int oldLeft, int oldTop, int oldRight, int oldBottom) {
        if (disposed) return;
        if (left == oldLeft && top == oldTop && right == oldRight && bottom == oldBottom) return;
        TextView tv = v instanceof TextView ? (TextView) v : viewRef.get();
        if (tv == null) return;
        hasLastVis = false;
        syncPlayback(tv);
    }

    @Override
    public boolean onPreDraw() {
        TextView tv = viewRef.get();
        if (disposed || tv == null) {
            disarmListeners(tv);
            return true;
        }
        syncPlayback(tv);
        return true;
    }
}
