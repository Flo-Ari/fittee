package com.fittee.app;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.net.URI;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;

public final class FeedbackGatewayTest {
    private static final String ORIGIN = "https://feedback.example.test";
    private static final String ID = "b".repeat(32);

    @Test public void feedbackPostsOnlyOriginalBodyToFixedAppRoute() throws Exception {
        String original = "  好 🚴 \n\n保留这行\t\r\n";
        var gateway = new FeedbackGateway(ORIGIN, (endpoint, id, body) -> {
            assertEquals(URI.create(ORIGIN + "/v1/apps/fittee/feedback"), endpoint);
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
        assertEquals(Feedback.Result.SENT, gateway.send(ID, original));
    }

    @Test public void onlyMatchingReceiptsConfirmOrRejectAWrite() throws Exception {
        assertEquals(Feedback.Result.SENT, send(receipt(200, "sent", ID)));
        assertEquals(Feedback.Result.REJECTED, send(receipt(422, "rejected", ID)));
        assertEquals(Feedback.Result.UNKNOWN, send(receipt(201, "sent", "c".repeat(32))));
        assertEquals(Feedback.Result.UNKNOWN, send(receipt(422, "rejected", "c".repeat(32))));
        for (int code : new int[]{202, 409, 429, 503}) {
            assertEquals(Feedback.Result.UNKNOWN, send(receipt(code, "sent", ID)));
        }
    }

    private static Feedback.Result send(FeedbackGateway.Response response) throws Exception {
        return new FeedbackGateway(ORIGIN, (endpoint, id, body) -> response).send(ID, "建议");
    }

    private static FeedbackGateway.Response receipt(int code, String status, String id) {
        return response(code, new JSONObject(java.util.Map.of("submissionId", id, "status", status)));
    }

    private static FeedbackGateway.Response response(int code, JSONObject data) {
        return new FeedbackGateway.Response(code, data.toString().getBytes(StandardCharsets.UTF_8));
    }
}
