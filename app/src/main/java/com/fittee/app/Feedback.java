package com.fittee.app;

import android.content.Context;
import android.content.SharedPreferences;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

final class Feedback {
    private static final int MAX_BYTES = 16_384;

    enum State { IDLE, SENDING, UNAVAILABLE, FAILED, UNKNOWN, SAVE_FAILED, SENT }
    enum Result { SENT, REJECTED, UNREACHED, UNKNOWN }

    private static Feedback instance;
    private final SharedPreferences store;
    private final FeedbackGateway gateway;
    private State outcome = State.IDLE;
    private CompletableFuture<Void> active;

    static synchronized Feedback forApp(Context context) {
        if (instance == null) {
            Context app = context.getApplicationContext();
            String origin = app.getString(R.string.feedback_origin);
            instance = new Feedback(app.getSharedPreferences("feedback", Context.MODE_PRIVATE),
                    origin.isEmpty() ? null : new FeedbackGateway(origin));
        }
        return instance;
    }

    Feedback(SharedPreferences store, FeedbackGateway gateway) {
        this.store = store;
        this.gateway = gateway;
    }

    static boolean validBody(String text) {
        return text.codePoints().anyMatch(c -> !Character.isWhitespace(c) && !Character.isSpaceChar(c) && c != 0xfeff)
                && StandardCharsets.UTF_8.newEncoder().canEncode(text)
                && text.getBytes(StandardCharsets.UTF_8).length <= MAX_BYTES;
    }

    synchronized String draft() {
        return store.getString("draft", "");
    }

    synchronized State state() {
        if (active != null) return State.SENDING;
        if (outcome == State.IDLE && store.getBoolean("pending", false)) return State.UNKNOWN;
        return outcome;
    }

    synchronized boolean draftLocked() {
        return active != null || store.getBoolean("pending", false);
    }

    synchronized void saveDraft(String text) {
        if (draftLocked() || text.equals(draft())) return;
        store.edit().putString("draft", text).remove("id").apply();
        if (outcome == State.SENT || outcome == State.FAILED || outcome == State.UNAVAILABLE) outcome = State.IDLE;
    }

    synchronized void send() {
        String body = draft();
        if (active != null || !validBody(body)) return;
        if (gateway == null) {
            outcome = State.UNAVAILABLE;
            return;
        }
        active = CompletableFuture.runAsync(() -> {
            State next;
            try {
                next = submit(body);
            } catch (Exception failure) {
                next = State.UNKNOWN;
            }
            synchronized (this) {
                outcome = next;
                active = null;
            }
        });
    }

    synchronized void whenFinished(Runnable action) {
        if (active == null) action.run();
        else active.thenRun(action);
    }

    private State submit(String body) throws Exception {
        String previousId = store.getString("id", null);
        String id = previousId == null ? UUID.randomUUID().toString().replace("-", "") : previousId;
        boolean wasPending = store.getBoolean("pending", false);
        // Persist the key and exact draft before any request, including across process death.
        if (!store.edit().putString("id", id).putBoolean("pending", true).commit()) return State.SAVE_FAILED;
        return switch (gateway.send(id, body)) {
            case SENT -> {
                store.edit().clear().apply();
                yield State.SENT;
            }
            case REJECTED -> {
                store.edit().remove("pending").apply();
                yield State.FAILED;
            }
            case UNREACHED -> {
                if (wasPending) yield State.UNKNOWN;
                store.edit().remove("pending").apply();
                yield State.FAILED;
            }
            case UNKNOWN -> State.UNKNOWN;
        };
    }
}
