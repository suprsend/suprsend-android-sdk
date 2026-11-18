package app.suprsend.user.preference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.robolectric.Shadows.shadowOf;

import android.os.Looper;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import app.suprsend.Emitter;
import app.suprsend.base.Cancellable;

/** Java callers: plain lambdas, optional args left out, no-argument cancel(), and no kotlinx or Unit types. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class PreferencesJavaInteropTest {

    @Test
    public void callbackFormsWorkWithJavaLambdas() {
        Preferences preferences = new Preferences(new Emitter());
        AtomicReference<CategoryAPIResponse> category = new AtomicReference<>();
        AtomicReference<CategoryAPIResponse> digest = new AtomicReference<>();
        AtomicBoolean cancelledCalled = new AtomicBoolean(false);

        preferences.getCategory("", category::set);
        preferences.updateDigestScheduleInCategory("", new UpdateCategoryDigestSchedulePayload("daily"), digest::set);
        Cancellable request = preferences.getCategory("", response -> cancelledCalled.set(true));
        request.cancel();

        shadowOf(Looper.getMainLooper()).idle();

        assertEquals("Category parameter is missing", category.get().getError().getMessage());
        assertEquals("Category parameter is missing", digest.get().getError().getMessage());
        assertFalse(cancelledCalled.get());
    }
}
