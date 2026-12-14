package com.glasstv.launcher;

import android.inputmethodservice.InputMethodService;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;

/**
 * Minimal local IME that receives text from the phone web remote over LAN
 * and commits it directly into any focused login or search field on the TV.
 */
public final class RemoteKeyboardService extends InputMethodService {

    private static volatile RemoteKeyboardService activeInstance;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Override
    public void onCreate() {
        super.onCreate();
        activeInstance = this;
    }

    @Override
    public void onDestroy() {
        if (activeInstance == this) {
            activeInstance = null;
        }
        super.onDestroy();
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
                    EditorInfo info = service.getCurrentInputEditorInfo();
                    int action = info != null ? (info.imeOptions & EditorInfo.IME_MASK_ACTION) : EditorInfo.IME_ACTION_NONE;
                    if (action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
                        connection.performEditorAction(action);
                    } else {
                        service.sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER);
                    }
                }
            }
        });
        return true;
    }
}
