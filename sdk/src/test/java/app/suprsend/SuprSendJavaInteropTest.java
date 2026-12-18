package app.suprsend;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.os.Looper;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import app.suprsend.base.Cancellable;
import app.suprsend.model.ApiResponse;
import app.suprsend.testing.FakeNetworkClient;
import app.suprsend.user.LocationPermission;
import app.suprsend.user.User;

/** Java callers: plain lambdas, optional args left out, IdentifyOptions, and no kotlinx or Unit types. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class SuprSendJavaInteropTest {

    @Test
    public void callbackFormsWorkWithJavaLambdas() throws InterruptedException {
        SSInternal.INSTANCE.setContext(RuntimeEnvironment.getApplication());
        SSInternal.INSTANCE.setNetworkClient(new FakeNetworkClient());
        SuprSend suprSend = SuprSend.getShared(); // @JvmStatic: no Companion needed
        User user = suprSend.getUser();
        AtomicReference<ApiResponse> identified = new AtomicReference<>();
        AtomicReference<ApiResponse> email = new AtomicReference<>();
        AtomicBoolean cancelledCalled = new AtomicBoolean(false);

        AtomicInteger others = new AtomicInteger();

        suprSend.identify("U1", new SuprSend.IdentifyOptions(null, "T1"), identified::set);
        user.addEmail("nope", email::set);
        Cancellable request = suprSend.track("viewed", response -> cancelledCalled.set(true));
        request.cancel();
        // The other overloads Java sees; each must still call back.
        suprSend.identify("U2", response -> others.incrementAndGet());
        suprSend.track("viewed", new JSONObject(), response -> others.incrementAndGet());
        suprSend.track("viewed", new JSONObject(), new SuprSend.TrackOptions("T2"), response -> others.incrementAndGet());
        user.set("plan", "pro", response -> others.incrementAndGet());
        // setLocation: every mix of the optional time, permission and precision, none needing null.
        user.setLocation(12.97, 77.59, 25.0, response -> others.incrementAndGet());
        user.setLocation(12.97, 77.59, 25.0, 1_700_000_000_000L, response -> others.incrementAndGet());
        user.setLocation(12.97, 77.59, 25.0, LocationPermission.WHILE_USING, response -> others.incrementAndGet());
        user.setLocation(12.97, 77.59, 25.0, 1_700_000_000_000L, LocationPermission.WHILE_USING, response -> others.incrementAndGet());
        user.setLocation(12.97, 77.59, 25.0, "fine", response -> others.incrementAndGet());
        user.setLocation(12.97, 77.59, 25.0, 1_700_000_000_000L, "fine", response -> others.incrementAndGet());
        user.setLocation(12.97, 77.59, 25.0, LocationPermission.GRANTED, "fine", response -> others.incrementAndGet());
        user.setLocation(12.97, 77.59, 25.0, 1_700_000_000_000L, LocationPermission.GRANTED, "fine", response -> others.incrementAndGet());
        suprSend.reset(false, response -> others.incrementAndGet());

        long deadline = System.currentTimeMillis() + 3000;
        while ((identified.get() == null || email.get() == null || others.get() < 13) && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(10);
        }

        assertNotNull(identified.get());
        assertEquals("provided email is invalid", email.get().getError().getMessage());
        assertEquals(13, others.get());
        assertFalse(cancelledCalled.get());
    }

    @Test
    public void refreshCallbackWorksFromJava() throws InterruptedException {
        FakeNetworkClient server = signedOut();
        String expired = jwt(System.currentTimeMillis() / 1000 - 60);
        String fresh = jwt(System.currentTimeMillis() / 1000 + 3600);
        AtomicReference<String> oldToken = new AtomicReference<>();
        AtomicInteger refreshes = new AtomicInteger();
        RefreshUserTokenCallback callback = (oldUserToken, tokenPayload, completion) -> {
            refreshes.incrementAndGet();
            oldToken.set(oldUserToken);
            new Thread(() -> {
                completion.complete(fresh);
                completion.complete("ignored"); // only the first call counts
            }).start();
        };
        AtomicReference<ApiResponse> identified = new AtomicReference<>();

        SuprSend.getShared().identify("J1", new SuprSend.IdentifyOptions(expired, null, callback), identified::set);
        await(identified);

        assertTrue(identified.get().isSuccess());
        assertEquals(1, refreshes.get());
        assertEquals(expired, oldToken.get());
        assertEquals(fresh, server.getRequests().get(0).getHeaders().get("x-ss-signature"));
        assertEquals(fresh, SSInternal.INSTANCE.getToken());
    }

    @Test
    public void throwingRefreshCallbackStillSendsTheRequest() throws InterruptedException {
        FakeNetworkClient server = signedOut();
        String expired = jwt(System.currentTimeMillis() / 1000 - 60);
        RefreshUserTokenCallback callback = (oldUserToken, tokenPayload, completion) -> {
            throw new IllegalStateException("backend down");
        };
        AtomicReference<ApiResponse> identified = new AtomicReference<>();

        SuprSend.getShared().identify("J1", new SuprSend.IdentifyOptions(expired, null, callback), identified::set);
        await(identified);

        assertTrue(identified.get().isSuccess());
        assertEquals(expired, server.getRequests().get(0).getHeaders().get("x-ss-signature"));
    }

    /** Nobody signed in, requests going to a fresh fake server. */
    @Test
    public void fcmTokenGetterWorksFromJava() throws InterruptedException {
        signedOut();
        SSInternal.INSTANCE.registerDeviceFcmToken("tokJ"); // nobody signed in: saved, nothing sent

        assertEquals("tokJ", SuprSend.getShared().getFcmToken());
    }

    private static FakeNetworkClient signedOut() throws InterruptedException {
        SSInternal.INSTANCE.setContext(RuntimeEnvironment.getApplication());
        FakeNetworkClient server = new FakeNetworkClient();
        SSInternal.INSTANCE.setNetworkClient(server);
        AtomicReference<ApiResponse> reset = new AtomicReference<>();
        SuprSend.getShared().reset(false, reset::set);
        await(reset);
        server.getRequests().clear();
        return server;
    }

    private static void await(AtomicReference<?> result) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 3000;
        while (result.get() == null && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(10);
        }
        assertNotNull(result.get());
    }

    private static String jwt(long expiresAtSeconds) {
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        String header = encoder.encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String payload = encoder.encodeToString(("{\"exp\":" + expiresAtSeconds + "}").getBytes(StandardCharsets.UTF_8));
        return header + "." + payload + ".sig";
    }
}
