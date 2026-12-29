package com.fittee.app;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.net.URI;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

public final class FeedbackGatewayTest {
    private static final String ORIGIN = "https://feedback.example.test";
    private static final String SECRET = "a".repeat(64);
    private static final String ID = "b".repeat(32);
    private static final String AUTH_URL = "https://github.com/login/oauth/authorize"
            + "?redirect_uri=https%3A%2F%2Ffeedback.example.test%2Fv1%2Fauth%2Fgithub"
            + "&state=fittee." + "c".repeat(64) + "&code_challenge_method=S256&code_challenge=" + "D".repeat(43);

    @Test public void authorizationOnlyAcceptsTheExpectedBrowserTarget() throws Exception {
        assertEquals(URI.create(AUTH_URL), start(AUTH_URL).authorization());
        for (String url : new String[]{
                AUTH_URL.replace("github.com", "github.com.example.test"),
                AUTH_URL.replace("github.com", "github.com:8443"),
                AUTH_URL.replace("feedback.example.test", "other.example.test"),
                AUTH_URL.replace("S256", "plain"),
                AUTH_URL.replace("state=fittee.", "state=bookee."),
                AUTH_URL + "&code_challenge_method=S256"
        }) assertThrows(Exception.class, () -> start(url));
    }

    @Test public void feedbackPostsOnlyOriginalBodyToFixedAppRoute() throws Exception {
        String original = "  好 🚴 \n\n保留这行\t\r\n";
        var gateway = new FeedbackGateway(ORIGIN, (endpoint, secret, id, body) -> {
            assertEquals(URI.create(ORIGIN + "/v1/apps/fittee/feedback"), endpoint);
            assertEquals(SECRET, secret);
            assertEquals(ID, id);
            try {
                var data = new JSONObject(new String(body, StandardCharsets.UTF_8));
                assertEquals(1, data.length());
                assertEquals(original, data.getString("body"));
            } catch (JSONException invalid) {
                throw new AssertionError(invalid);
            }
            return receipt(201, "sent", id);
        });
        assertEquals(Feedback.Result.SENT, gateway.send(SECRET, ID, original));
    }

    @Test public void onlyMatchingReceiptsConfirmOrRejectAWrite() throws Exception {
        assertEquals(Feedback.Result.SENT, send(receipt(200, "sent", ID)));
        assertEquals(Feedback.Result.REJECTED, send(receipt(422, "rejected", ID)));
        assertEquals(Feedback.Result.WRONG_ACCOUNT, send(receipt(409, "wrong_account", ID)));
        assertEquals(Feedback.Result.AUTH_REQUIRED, send(receipt(401, "unauthorized", ID)));
        assertEquals(Feedback.Result.UNKNOWN, send(receipt(201, "sent", "c".repeat(32))));
        assertEquals(Feedback.Result.UNKNOWN, send(receipt(422, "rejected", "c".repeat(32))));
        for (int code : new int[]{202, 429, 503}) {
            assertEquals(Feedback.Result.UNKNOWN, send(receipt(code, "sent", ID)));
        }
    }

    private static FeedbackGateway.Login start(String authorizationUrl) throws Exception {
        var response = new JSONObject().put("secret", SECRET).put("authorizationUrl", authorizationUrl).put("expiresIn", 600);
        var gateway = new FeedbackGateway(ORIGIN, (endpoint, secret, id, body) -> {
            assertEquals(URI.create(ORIGIN + "/v1/apps/fittee/auth/start"), endpoint);
            assertNull(secret);
            assertNull(id);
            assertNull(body);
            return response(201, response);
        });
        return gateway.start();
    }

    private static Feedback.Result send(FeedbackGateway.Response response) throws Exception {
        return new FeedbackGateway(ORIGIN, (endpoint, secret, id, body) -> response).send(SECRET, ID, "建议");
    }

    private static FeedbackGateway.Response receipt(int code, String status, String id) {
        return response(code, new JSONObject(java.util.Map.of("submissionId", id, "status", status)));
    }

    private static FeedbackGateway.Response response(int code, JSONObject data) {
        return new FeedbackGateway.Response(code, data.toString().getBytes(StandardCharsets.UTF_8));
    }
}
