package app.mightymorphing.extension.joey;

import android.app.Activity;
import android.content.Context;
import android.graphics.Rect;
import android.os.Build;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.webkit.WebView;
import android.widget.EditText;

import java.util.WeakHashMap;

/**
 * Automatically focuses the reply editor and pops up the soft keyboard when replying
 * to a comment or post, or editing a comment, in both Markdown and Fancy editors.
 */
public final class ReplyKeyboard {
    private static final WeakHashMap<Activity, Boolean> PENDING_RICH = new WeakHashMap<>();

    private ReplyKeyboard() {
    }

    /** Called at the end of ReplyActivity.onCreate. */
    public static void onReplyCreate(Activity activity) {
        try {
            if (!isAlive(activity)) return;
            View header = findByName(activity, "composeMessageHeader");
            if (header != null && header.getVisibility() == View.VISIBLE) return;

            Window window = activity.getWindow();
            if (window != null) {
                int adjust = window.getAttributes().softInputMode
                        & WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST;
                if (adjust == 0) adjust = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;
                window.setSoftInputMode(
                        WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE | adjust);
            }

            View editor = activeEditor(activity);
            if (editor instanceof EditText) {
                revealOnFocus(activity, editor, false);
                return;
            }
            if (editor instanceof WebView) {
                PENDING_RICH.put(activity, Boolean.TRUE);
                editor.postDelayed(() -> {
                    try {
                        if (isAlive(activity) && Boolean.TRUE.equals(PENDING_RICH.remove(activity))) {
                            if (editor.getVisibility() == View.VISIBLE) {
                                revealOnFocus(activity, editor, true);
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                }, 600L);
            }
        } catch (Throwable ignored) {
        }
    }

    /** Returns true when the IME is currently visible or the active editor has focus. */
    public static boolean shouldPreserveIme(Activity activity) {
        if (!isAlive(activity)) return false;
        Window window = activity.getWindow();
        if (window != null && isImeVisible(window.getDecorView())) {
            return true;
        }
        View editor = activeEditor(activity);
        return editor != null && editor.hasFocus();
    }

    /** Re-asserts editor focus and restores the soft keyboard if a UI resize dismissed it. */
    public static void preserveIme(Activity activity) {
        if (!isAlive(activity)) return;
        View target = activeEditor(activity);
        if (target == null) return;
        Runnable keep = () -> {
            try {
                if (!isAlive(activity)
                        || target.getVisibility() != View.VISIBLE
                        || !target.hasWindowFocus()) {
                    return;
                }
                if (!target.hasFocus()) {
                    target.requestFocus();
                }
                Window window = activity.getWindow();
                if (window == null || isImeVisible(window.getDecorView())) {
                    return;
                }
                if (target instanceof WebView) {
                    ((WebView) target).evaluateJavascript(
                            "(function(){var e=document.querySelector('[contenteditable=\"true\"]')"
                                    + "||document.querySelector('[contenteditable]')||document.body;"
                                    + "if(e){e.focus();}})();",
                            null);
                }
                showIme(target);
            } catch (Throwable ignored) {
            }
        };
        target.post(keep);
        target.postDelayed(keep, 120L);
    }

    private static View activeEditor(Activity activity) {
        if (!isAlive(activity)) return null;
        View edit = findByName(activity, "ReplyEditor");
        if (edit instanceof EditText && edit.getVisibility() == View.VISIBLE) {
            return edit;
        }
        View webView = findByName(activity, "editor_webview");
        if (webView instanceof WebView && webView.getVisibility() == View.VISIBLE) {
            return webView;
        }
        return null;
    }

    /** Called when EditorActivity's Fancy/WYSIWYG WebView signals initizationStuff() is done. */
    public static void onRichEditorReady(Activity activity) {
        try {
            if (!isAlive(activity) || !Boolean.TRUE.equals(PENDING_RICH.remove(activity))) return;
            View webView = findByName(activity, "editor_webview");
            if (webView instanceof WebView && webView.getVisibility() == View.VISIBLE) {
                revealOnFocus(activity, webView, true);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void revealOnFocus(Activity activity, View target, boolean isWebView) {
        if (!isAlive(activity) || target == null) return;
        target.requestFocus();
        final boolean[] done = {false};
        final ViewTreeObserver.OnWindowFocusChangeListener[] listenerRef = {null};
        final Runnable trigger = () -> {
            if (done[0] || !isAlive(activity) || target.getVisibility() != View.VISIBLE) return;
            done[0] = true;
            ViewTreeObserver vto = target.getViewTreeObserver();
            if (vto.isAlive() && listenerRef[0] != null) {
                vto.removeOnWindowFocusChangeListener(listenerRef[0]);
            }
            if (isWebView) {
                showWebViewIme(activity, (WebView) target);
            } else {
                showEditTextIme(activity, (EditText) target);
            }
        };

        if (target.hasWindowFocus()) {
            target.post(trigger);
            return;
        }

        ViewTreeObserver vto = target.getViewTreeObserver();
        if (vto.isAlive()) {
            listenerRef[0] = hasFocus -> {
                if (hasFocus) target.post(trigger);
            };
            vto.addOnWindowFocusChangeListener(listenerRef[0]);
        }
        target.postDelayed(() -> {
            if (!done[0] && isAlive(activity) && target.hasWindowFocus()) {
                trigger.run();
            }
        }, 250L);
    }

    private static void showEditTextIme(Activity activity, EditText edit) {
        edit.requestFocus();
        if (edit.getSelectionStart() <= 0 && edit.getSelectionEnd() <= 0 && edit.length() > 0) {
            edit.setSelection(edit.length());
        }
        showIme(edit);
        edit.postDelayed(() -> {
            try {
                if (!isAlive(activity) || !edit.hasWindowFocus()) return;
                Window window = activity.getWindow();
                if (window != null && !isImeVisible(window.getDecorView())) {
                    edit.requestFocus();
                    showIme(edit);
                }
            } catch (Throwable ignored) {
            }
        }, 150L);
    }

    private static void showWebViewIme(Activity activity, WebView webView) {
        webView.requestFocus();
        webView.evaluateJavascript(
                "(function(){var e=document.querySelector('[contenteditable=\"true\"]')"
                        + "||document.querySelector('[contenteditable]')||document.body;"
                        + "if(e){e.focus();}})();",
                ignored -> {
                    webView.postDelayed(() -> {
                        try {
                            if (!isAlive(activity) || !webView.hasWindowFocus()) return;
                            webView.requestFocus();
                            showIme(webView);
                        } catch (Throwable ignored2) {
                        }
                    }, 50L);
                    webView.postDelayed(() -> {
                        try {
                            if (!isAlive(activity) || !webView.hasWindowFocus()) return;
                            Window window = activity.getWindow();
                            if (window == null || isImeVisible(window.getDecorView())) return;
                            if (webView.getWidth() <= 0 || webView.getHeight() <= 0) return;
                            dispatchTap(webView);
                        } catch (Throwable ignored2) {
                        }
                    }, 180L);
                });
    }

    private static void dispatchTap(WebView webView) {
        float density = webView.getResources().getDisplayMetrics().density;
        float x = Math.min(24f * density, webView.getWidth() / 2f);
        float y = Math.min(24f * density, webView.getHeight() / 2f);
        long now = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0);
        MotionEvent up = MotionEvent.obtain(now, now + 10L, MotionEvent.ACTION_UP, x, y, 0);
        try {
            down.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            up.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            webView.dispatchTouchEvent(down);
            webView.dispatchTouchEvent(up);
        } finally {
            down.recycle();
            up.recycle();
        }
    }

    private static void showIme(View target) {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = target.getWindowInsetsController();
            if (controller != null) controller.show(WindowInsets.Type.ime());
        }
        InputMethodManager manager = (InputMethodManager) target.getContext()
                .getSystemService(Context.INPUT_METHOD_SERVICE);
        if (manager != null) {
            manager.showSoftInput(target, InputMethodManager.SHOW_IMPLICIT);
        }
    }

    private static boolean isImeVisible(View decor) {
        if (decor == null) return false;
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsets insets = decor.getRootWindowInsets();
            return insets != null && insets.isVisible(WindowInsets.Type.ime());
        }
        Rect frame = new Rect();
        decor.getWindowVisibleDisplayFrame(frame);
        int height = decor.getRootView().getHeight();
        return height > 0 && height - frame.bottom > height / 6;
    }

    private static View findByName(Activity activity, String name) {
        int id = activity.getResources().getIdentifier(name, "id", activity.getPackageName());
        return id == 0 ? null : activity.findViewById(id);
    }

    private static boolean isAlive(Activity activity) {
        return activity != null && !activity.isFinishing() && !activity.isDestroyed();
    }
}
