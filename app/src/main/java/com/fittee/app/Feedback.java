package com.fittee.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.io.IOException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import javax.net.ssl.HttpsURLConnection;

final class Feedback {
    static final int MAX_LENGTH = 10_000;

    enum State { IDLE, SENDING, UNAVAILABLE, FAILED, UNKNOWN, SAVE_FAILED, SENT }
    enum Result { SENT, REJECTED, UNREACHED, UNKNOWN }

    interface Transport {
        Result post(String id, String body) throws Exception;
    }

    private static Feedback instance;
    private final SharedPreferences store;
    private final Transport transport;
    private State outcome = State.IDLE;
    private CompletableFuture<Void> active;

    static synchronized Feedback forApp(Context context) {
        if (instance == null) {
            Context app = context.getApplicationContext();
            String url = app.getString(R.string.feedback_url);
            instance = new Feedback(app.getSharedPreferences("feedback", Context.MODE_PRIVATE),
                    url.isEmpty() ? null : (id, body) -> post(url, id, body));
        }
        return instance;
    }

    Feedback(SharedPreferences store, Transport transport) {
        this.store = store;
        this.transport = transport;
    }

    synchronized String draft() {
        return store.getString("draft", "");
    }

    synchronized State state() {
        if (active != null) return State.SENDING;
        if (outcome == State.SAVE_FAILED || outcome == State.UNAVAILABLE) return outcome;
        return store.getBoolean("pending", false) ? State.UNKNOWN : outcome;
    }

    synchronized void saveDraft(String text) {
        if (active != null || store.getBoolean("pending", false) || text.equals(draft())) return;
        store.edit().putString("draft", text).remove("id").apply();
        outcome = State.IDLE;
    }

    synchronized void send() {
        String body = draft();
        if (active != null || body.isBlank()) return;
        if (transport == null) {
            outcome = State.UNAVAILABLE;
            return;
        }
        String previousId = store.getString("id", null);
        String id = previousId == null ? UUID.randomUUID().toString() : previousId;
        boolean wasPending = store.getBoolean("pending", false);
        // Persist the key and exact draft before any request, including across process death.
        if (!store.edit().putString("id", id).putBoolean("pending", true).commit()) {
            outcome = State.SAVE_FAILED;
            return;
        }
        active = CompletableFuture.runAsync(() -> {
            Result result;
            try {
                result = transport.post(id, body);
            } catch (Exception failure) {
                result = Result.UNKNOWN;
            }
            finish(result, wasPending);
        });
    }

    synchronized void whenFinished(Runnable action) {
        if (active == null) action.run();
        else active.thenRun(action);
    }

    private synchronized void finish(Result result, boolean wasPending) {
        if (result == Result.UNREACHED) result = wasPending ? Result.UNKNOWN : Result.REJECTED;
        switch (result) {
            case SENT -> {
                store.edit().clear().apply();
                outcome = State.SENT;
            }
            case REJECTED -> {
                store.edit().remove("pending").apply();
                outcome = State.FAILED;
            }
            case UNKNOWN -> outcome = State.UNKNOWN;
        }
        active = null;
    }

    private static Result post(String url, String id, String body) throws Exception {
        byte[] bytes = new JSONObject().put("body", body).toString().getBytes(StandardCharsets.UTF_8);
        HttpsURLConnection request = (HttpsURLConnection) new URL(url).openConnection();
        try {
            request.setInstanceFollowRedirects(false);
            request.setConnectTimeout(10_000);
            request.setReadTimeout(25_000);
            request.setRequestMethod("POST");
            request.setDoOutput(true);
            request.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            request.setRequestProperty("Idempotency-Key", id);
            request.setFixedLengthStreamingMode(bytes.length);
            try {
                request.connect();
            } catch (IOException unavailable) {
                // A failure before providing a request body cannot publish a comment.
                return Result.UNREACHED;
            }
            try (var output = request.getOutputStream()) {
                output.write(bytes);
            }
            int code = request.getResponseCode();
            if (!"1".equals(request.getHeaderField("X-Fittee-Feedback"))) return Result.UNKNOWN;
            return switch (code) {
                case 204 -> Result.SENT;
                case 400, 503 -> Result.REJECTED;
                default -> Result.UNKNOWN;
            };
        } finally {
            request.disconnect();
        }
    }
}
