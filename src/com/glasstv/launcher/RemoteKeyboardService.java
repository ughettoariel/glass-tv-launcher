package com.glasstv.launcher;

import android.inputmethodservice.InputMethodService;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;

/**
 * Local IME that acts as a real-time text tunnel from the phone browser into
 * whichever input field is currently focused on the TV.
 */
public final class RemoteKeyboardService extends InputMethodService {

    private static volatile RemoteKeyboardService activeInstance;
    private static volatile boolean inputFocused;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Override
    public void onCreate() {
        super.onCreate();
        activeInstance = this;
    }

    @Override
    public void onStartInput(EditorInfo attribute, boolean restarting) {
        super.onStartInput(attribute, restarting);
        inputFocused = (attribute != null && attribute.inputType != EditorInfo.TYPE_NULL);
    }

    @Override
    public void onFinishInput() {
        inputFocused = false;
        super.onFinishInput();
    }

    @Override
    public void onDestroy() {
        inputFocused = false;
        if (activeInstance == this) {
            activeInstance = null;
        }
        super.onDestroy();
    }

    public static boolean isInputActive() {
        RemoteKeyboardService service = activeInstance;
        return service != null && inputFocused && service.getCurrentInputConnection() != null;
    }

    /**
     * Synchronizes the TV input field to match the exact phone buffer, handling
     * typing, backspace, paste, autocorrect, and iOS Face ID AutoFill atomically.
     */
    public static boolean syncRemoteText(final String fullText, final boolean submit) {
        final RemoteKeyboardService service = activeInstance;
        if (service == null) {
            return false;
        }
        service.mainHandler.post(new Runnable() {
            @Override
            public void run() {
                InputConnection connection = service.getCurrentInputConnection();
                if (connection == null) {
                    return;
                }
                String safeText = fullText == null ? "" : fullText;
                connection.beginBatchEdit();
                try {
                    CharSequence before = connection.getTextBeforeCursor(512, 0);
                    CharSequence after = connection.getTextAfterCursor(512, 0);
                    int beforeLen = before != null ? before.length() : 0;
                    int afterLen = after != null ? after.length() : 0;
                    if (beforeLen > 0 || afterLen > 0) {
                        connection.deleteSurroundingText(beforeLen, afterLen);
                    }
                    if (!safeText.isEmpty()) {
                        connection.commitText(safeText, 1);
                    }
                } finally {
                    connection.endBatchEdit();
                }
                if (submit) {
                    triggerSubmit(service, connection);
                }
            }
        });
        return true;
    }

    public static boolean commitRemoteText(final String text, final boolean submit) {
        final RemoteKeyboardService service = activeInstance;
        if (service == null) {
            return false;
        }
        service.mainHandler.post(new Runnable() {
            @Override
            public void run() {
                InputConnection connection = service.getCurrentInputConnection();
                if (connection == null) {
                    return;
                }
                if (text != null && !text.isEmpty()) {
                    connection.commitText(text, 1);
                }
                if (submit) {
                    triggerSubmit(service, connection);
                }
            }
        });
        return true;
    }

    private static void triggerSubmit(RemoteKeyboardService service, InputConnection connection) {
        EditorInfo info = service.getCurrentInputEditorInfo();
        int action = info != null ? (info.imeOptions & EditorInfo.IME_MASK_ACTION) : EditorInfo.IME_ACTION_NONE;
        if (action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
            connection.performEditorAction(action);
        } else {
            service.sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER);
        }
    }
}
