package com.fittee.app;

import android.content.Context;
import android.content.SharedPreferences;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

final class Feedback {
    private static final int MAX_BYTES = 16_384;

    enum State {
        IDLE, SENDING, UNAVAILABLE, FAILED, UNKNOWN, SAVE_FAILED, SENT,
        AUTH_WAITING, AUTH_READY, AUTH_REQUIRED, AUTH_FAILED, WRONG_ACCOUNT
    }
    enum Result { SENT, REJECTED, UNREACHED, UNKNOWN, AUTH_REQUIRED, WRONG_ACCOUNT }

    record Session(String secret, long expiresAt, boolean authorized) {}

    interface Sessions {
        Session load() throws Exception;
        void save(Session session) throws Exception;
    }

    private static Feedback instance;
    private final SharedPreferences store;
    private final FeedbackGateway gateway;
    private final Sessions sessions;
    private State outcome = State.IDLE;
    private URI authorization;
    private CompletableFuture<Void> active;

    static synchronized Feedback forApp(Context context) {
        if (instance == null) {
            Context app = context.getApplicationContext();
            String origin = app.getString(R.string.feedback_origin);
            instance = new Feedback(app.getSharedPreferences("feedback", Context.MODE_PRIVATE),
                    origin.isEmpty() ? null : new FeedbackGateway(origin),
                    new FeedbackSessionVault(app.getNoBackupFilesDir(), origin));
        }
        return instance;
    }

    Feedback(SharedPreferences store, FeedbackGateway gateway, Sessions sessions) {
        this.store = store;
        this.gateway = gateway;
        this.sessions = sessions;
    }

    static boolean validBody(String text) {
        return !text.isBlank() && StandardCharsets.UTF_8.newEncoder().canEncode(text)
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

    synchronized URI takeAuthorization() {
        URI url = authorization;
        authorization = null;
        return url;
    }

    synchronized void send() {
        act(outcome == State.AUTH_REQUIRED || outcome == State.WRONG_ACCOUNT);
    }

    synchronized void restartAuthorization() {
        act(true);
    }

    private void act(boolean restart) {
        String body = draft();
        if (active != null || !validBody(body)) return;
        if (gateway == null) {
            outcome = State.UNAVAILABLE;
            return;
        }
        active = CompletableFuture.runAsync(() -> {
            State next;
            try {
                Session session = restart ? null : sessions.load();
                if (session == null || session.expiresAt() <= System.currentTimeMillis()) next = authorize();
                else if (session.authorized()) next = submit(session.secret(), body);
                else next = checkAuthorization(session.secret());
            } catch (Exception failure) {
                next = State.AUTH_FAILED;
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

    private State authorize() throws Exception {
        FeedbackGateway.Login login = gateway.start();
        sessions.save(session(login.secret(), login.expiresIn(), false));
        synchronized (this) { authorization = login.authorization(); }
        return State.AUTH_WAITING;
    }

    private State checkAuthorization(String secret) throws Exception {
        FeedbackGateway.SessionCheck check = gateway.session(secret);
        if (check.waiting()) return State.AUTH_WAITING;
        if (check.expired()) {
            sessions.save(null);
            return State.AUTH_REQUIRED;
        }
        sessions.save(session(secret, check.expiresIn(), true));
        return State.AUTH_READY;
    }

    private static Session session(String secret, int seconds, boolean authorized) {
        return new Session(secret, System.currentTimeMillis() + seconds * 1000L, authorized);
    }

    private State submit(String secret, String body) throws Exception {
        String previousId = store.getString("id", null);
        String id = previousId == null ? UUID.randomUUID().toString().replace("-", "") : previousId;
        boolean wasPending = store.getBoolean("pending", false);
        // Persist the key and exact draft before any request, including across process death.
        if (!store.edit().putString("id", id).putBoolean("pending", true).commit()) return State.SAVE_FAILED;
        Result result;
        try {
            result = gateway.send(secret, id, body);
        } catch (Exception failure) {
            result = Result.UNKNOWN;
        }
        return switch (result) {
            case SENT -> {
                store.edit().clear().apply();
                yield State.SENT;
            }
            case REJECTED -> {
                store.edit().remove("id").remove("pending").apply();
                yield State.FAILED;
            }
            case UNREACHED -> {
                if (wasPending) yield State.UNKNOWN;
                store.edit().remove("pending").apply();
                yield State.FAILED;
            }
            case AUTH_REQUIRED, WRONG_ACCOUNT -> {
                sessions.save(null);
                yield result == Result.WRONG_ACCOUNT ? State.WRONG_ACCOUNT : State.AUTH_REQUIRED;
            }
            case UNKNOWN -> State.UNKNOWN;
        };
    }
}
