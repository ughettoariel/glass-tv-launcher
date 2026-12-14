package com.glasstv.launcher;

import android.accessibilityservice.AccessibilityService;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

/**
 * Provides global Back, Home, and native focus-tree D-pad navigation
 * for the local LAN web remote on Android TV 11.
 */
public final class RemoteControlService extends AccessibilityService {

    private static volatile RemoteControlService activeInstance;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        activeInstance = this;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onDestroy() {
        if (activeInstance == this) {
            activeInstance = null;
        }
        super.onDestroy();
    }

    public static boolean isConnected() {
        return activeInstance != null;
    }

    public static boolean isEditableFocused() {
        RemoteControlService service = activeInstance;
        if (service == null) {
            return false;
        }
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        if (root == null) {
            return false;
        }
        try {
            AccessibilityNodeInfo focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (focused == null) {
                return false;
            }
            try {
                return focused.isEditable();
            } finally {
                focused.recycle();
            }
        } catch (Throwable ignored) {
            return false;
        } finally {
            root.recycle();
        }
    }

    public static boolean setFocusedText(final String text, final boolean submit) {
        final RemoteControlService service = activeInstance;
        if (service == null) {
            return false;
        }
        service.mainHandler.post(new Runnable() {
            @Override
            public void run() {
                AccessibilityNodeInfo root = service.getRootInActiveWindow();
                if (root == null) {
                    return;
                }
                try {
                    AccessibilityNodeInfo focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
                    if (focused == null) {
                        return;
                    }
                    try {
                        if (focused.isEditable()) {
                            Bundle args = new Bundle();
                            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                                    text == null ? "" : text);
                            focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
                            if (submit) {
                                focused.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                            }
                        }
                    } finally {
                        focused.recycle();
                    }
                } catch (Throwable ignored) {
                } finally {
                    root.recycle();
                }
            }
        });
        return true;
    }

    public static boolean performBack() {
        final RemoteControlService service = activeInstance;
        if (service == null) {
            return false;
        }
        service.mainHandler.post(new Runnable() {
            @Override
            public void run() {
                service.performGlobalAction(GLOBAL_ACTION_BACK);
            }
        });
        return true;
    }

    public static boolean performHome() {
        final RemoteControlService service = activeInstance;
        if (service == null) {
            return false;
        }
        service.mainHandler.post(new Runnable() {
            @Override
            public void run() {
                service.performGlobalAction(GLOBAL_ACTION_HOME);
            }
        });
        return true;
    }

    public static boolean performDpad(final String action) {
        final RemoteControlService service = activeInstance;
        if (service == null) {
            return false;
        }
        service.mainHandler.post(new Runnable() {
            @Override
            public void run() {
                AccessibilityNodeInfo root = service.getRootInActiveWindow();
                if (root == null) {
                    return;
                }
                try {
                    AccessibilityNodeInfo focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
                    if (focused == null) {
                        focused = root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY);
                    }
                    if ("ok".equals(action)) {
                        if (focused != null) {
                            focused.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                            focused.recycle();
                        }
                        return;
                    }
                    int direction = mapDirection(action);
                    if (direction == 0) {
                        if (focused != null) {
                            focused.recycle();
                        }
                        return;
                    }
                    AccessibilityNodeInfo anchor = focused != null ? focused : root;
                    AccessibilityNodeInfo next = anchor.focusSearch(direction);
                    if (next != null) {
                        next.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
                        next.recycle();
                    }
                    if (focused != null) {
                        focused.recycle();
                    }
                } catch (Throwable ignored) {
                } finally {
                    root.recycle();
                }
            }
        });
        return true;
    }

    private static int mapDirection(String action) {
        if ("up".equals(action)) {
            return View.FOCUS_UP;
        }
        if ("down".equals(action)) {
            return View.FOCUS_DOWN;
        }
        if ("left".equals(action)) {
            return View.FOCUS_LEFT;
        }
        if ("right".equals(action)) {
            return View.FOCUS_RIGHT;
        }
        return 0;
    }
}
