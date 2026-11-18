package app.suprsend.base;

import androidx.annotation.NonNull;
import androidx.annotation.UiThread;

/**
 * Receives an SDK response on the main thread. Declared in Java so lambdas work from Java and every Kotlin version.
 *
 * @param <T> the response type, for example {@code PreferenceAPIResponse}
 */
public interface ResponseCallback<T> {

    @UiThread
    void onResponse(@NonNull T response);
}
