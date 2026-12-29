package com.fittee.app;

import org.json.JSONObject;

import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import javax.net.ssl.HttpsURLConnection;

final class FeedbackGateway {
    private static final String APP_PATH = "/v1/apps/fittee";
    private final String origin;
    private final Exchange exchange;

    record Login(String secret, URI authorization, int expiresIn) {}
    record SessionCheck(int expiresIn) {
        boolean waiting() { return expiresIn == 0; }
        boolean expired() { return expiresIn < 0; }
    }
    record Response(int code, byte[] body) {
        JSONObject json() throws Exception { return Backup.object(Backup.utf8(body)); }
    }

    interface Exchange {
        Response post(URI endpoint, String secret, String id, byte[] body) throws IOException;
    }

    private static final class Unreached extends IOException {
        private static final long serialVersionUID = 1L;
    }

    FeedbackGateway(String origin) {
        this(origin, FeedbackGateway::https);
    }

    FeedbackGateway(String origin, Exchange exchange) {
        this.origin = origin;
        this.exchange = exchange;
    }

    Login start() throws Exception {
        Response response = post("/auth/start", null, null, null);
        if (response.code() != 201) throw new IOException("Could not start feedback authorization");
        JSONObject data = response.json();
        String secret = data.getString("secret");
        int expiresIn = data.getInt("expiresIn");
        if (!validSecret(secret) || expiresIn != 600) throw new IOException("Invalid feedback session");
        return new Login(secret, authorizationUrl(data.getString("authorizationUrl")), expiresIn);
    }

    SessionCheck session(String secret) throws Exception {
        Response response = post("/auth/session", secret, null, null);
        if (response.code() == 202) return new SessionCheck(0);
        if (response.code() == 401) return new SessionCheck(-1);
        if (response.code() != 200) throw new IOException("Could not check feedback authorization");
        int expiresIn = response.json().getInt("expiresIn");
        if (expiresIn < 0 || expiresIn > 3600) throw new IOException("Invalid feedback session lifetime");
        return new SessionCheck(expiresIn == 0 ? -1 : expiresIn);
    }

    Feedback.Result send(String secret, String id, String body) throws Exception {
        byte[] bytes = new JSONObject().put("body", body).toString().getBytes(StandardCharsets.UTF_8);
        Response response;
        try {
            response = post("/feedback", secret, id, bytes);
        } catch (Unreached error) {
            return Feedback.Result.UNREACHED;
        }
        int code = response.code();
        if (code == 401) return Feedback.Result.AUTH_REQUIRED;
        if (code != 200 && code != 201 && code != 409 && code != 422) return Feedback.Result.UNKNOWN;
        JSONObject receipt = response.json();
        if (!id.equals(receipt.optString("submissionId"))) return Feedback.Result.UNKNOWN;
        String status = receipt.optString("status");
        if ((code == 201 || code == 200) && status.equals("sent")) return Feedback.Result.SENT;
        if (code == 422 && status.equals("rejected")) return Feedback.Result.REJECTED;
        if (code == 409 && status.equals("wrong_account")) return Feedback.Result.WRONG_ACCOUNT;
        return Feedback.Result.UNKNOWN;
    }

    static boolean validSecret(String secret) {
        return secret.matches("[0-9a-f]{64}");
    }

    private URI authorizationUrl(String value) throws IOException {
        URI uri = URI.create(value);
        if (!"https".equalsIgnoreCase(uri.getScheme()) || !"github.com".equalsIgnoreCase(uri.getHost())
                || uri.getRawUserInfo() != null || (uri.getPort() != -1 && uri.getPort() != 443)
                || !"/login/oauth/authorize".equals(uri.getRawPath()) || uri.getRawQuery() == null
                || uri.getRawFragment() != null) {
            throw new IOException("Invalid GitHub authorization URL");
        }
        var query = new HashMap<String, String>();
        for (String parameter : uri.getRawQuery().split("&")) {
            String[] pair = parameter.split("=", 2);
            if (pair.length != 2 || query.put(URLDecoder.decode(pair[0], "UTF-8"),
                    URLDecoder.decode(pair[1], "UTF-8")) != null) {
                throw new IOException("Invalid GitHub authorization parameters");
            }
        }
        if (!"S256".equals(query.get("code_challenge_method"))
                || !query.getOrDefault("code_challenge", "").matches("[A-Za-z0-9_-]{43}")
                || !query.getOrDefault("state", "").matches("fittee\\.[0-9a-f]{64}")
                || !(origin + "/v1/auth/github").equals(query.get("redirect_uri"))) {
            throw new IOException("Invalid GitHub authorization callback or challenge");
        }
        return uri;
    }

    private Response post(String path, String secret, String id, byte[] body) throws IOException {
        return exchange.post(URI.create(origin + APP_PATH + path), secret, id, body);
    }

    private static Response https(URI endpoint, String secret, String id, byte[] body) throws IOException {
        HttpsURLConnection request = (HttpsURLConnection) endpoint.toURL().openConnection();
        try {
            request.setInstanceFollowRedirects(false);
            request.setConnectTimeout(10_000);
            request.setReadTimeout(25_000);
            request.setRequestMethod("POST");
            request.setRequestProperty("Accept", "application/json");
            if (secret != null) request.setRequestProperty("Authorization", "Bearer " + secret);
            if (body != null) {
                request.setDoOutput(true);
                request.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                request.setRequestProperty("Idempotency-Key", id);
                request.setFixedLengthStreamingMode(body.length);
            }
            try {
                request.connect();
            } catch (IOException error) {
                // A failure before supplying a JSON body cannot publish a comment.
                throw new Unreached();
            }
            if (body != null) {
                try (var output = request.getOutputStream()) {
                    output.write(body);
                }
            }
            int code = request.getResponseCode();
            if (code == 200 || code == 201 || code == 409 || code == 422) {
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
