package com.fittee.app;

import org.json.JSONObject;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import javax.net.ssl.HttpsURLConnection;

final class FeedbackGateway {
    private final URI endpoint;
    private final Exchange exchange;

    record Response(int code, byte[] body) {}

    interface Exchange {
        Response post(URI endpoint, String id, byte[] body) throws IOException;
    }

    private static final class Unreached extends IOException {
        private static final long serialVersionUID = 1L;
    }

    FeedbackGateway(String origin) {
        this(origin, FeedbackGateway::https);
    }

    FeedbackGateway(String origin, Exchange exchange) {
        this.endpoint = URI.create(origin + "/v1/apps/fittee/feedback");
        this.exchange = exchange;
    }

    Feedback.Result send(String id, String body) throws Exception {
        byte[] bytes = new JSONObject().put("body", body).toString().getBytes(StandardCharsets.UTF_8);
        Response response;
        try {
            response = exchange.post(endpoint, id, bytes);
        } catch (Unreached error) {
            return Feedback.Result.UNREACHED;
        }
        int code = response.code();
        if (code != 200 && code != 201 && code != 422) return Feedback.Result.UNKNOWN;
        JSONObject receipt = Backup.object(Backup.utf8(response.body()));
        if (!id.equals(receipt.optString("submissionId"))) return Feedback.Result.UNKNOWN;
        String status = receipt.optString("status");
        if ((code == 201 || code == 200) && status.equals("sent")) return Feedback.Result.SENT;
        if (code == 422 && status.equals("rejected")) return Feedback.Result.REJECTED;
        return Feedback.Result.UNKNOWN;
    }

    private static Response https(URI endpoint, String id, byte[] body) throws IOException {
        HttpsURLConnection request = (HttpsURLConnection) endpoint.toURL().openConnection();
        try {
            request.setInstanceFollowRedirects(false);
            request.setConnectTimeout(10_000);
            request.setReadTimeout(25_000);
            request.setRequestMethod("POST");
            request.setRequestProperty("Accept", "application/json");
            request.setRequestProperty("User-Agent", "Fittee-feedback");
            request.setDoOutput(true);
            request.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            request.setRequestProperty("Idempotency-Key", id);
            request.setFixedLengthStreamingMode(body.length);
            try {
                request.connect();
            } catch (IOException error) {
                // A failure before supplying a JSON body cannot publish a comment.
                throw new Unreached();
            }
            try (var output = request.getOutputStream()) {
                output.write(body);
            }
            int code = request.getResponseCode();
            if (code == 200 || code == 201 || code == 422) {
                try (var input = code < 400 ? request.getInputStream() : request.getErrorStream()) {
                    if (input != null) return new Response(code, Backup.read(input, 8_192));
                }
            }
            return new Response(code, new byte[0]);
        } finally {
            request.disconnect();
        }
    }
}
