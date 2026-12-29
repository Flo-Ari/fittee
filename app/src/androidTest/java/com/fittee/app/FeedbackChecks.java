package com.fittee.app;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Predicate;

final class FeedbackChecks {
    private static final String BODY = "  建议 🚴\n\n第二行\t \n";
    private static final String ORIGIN = "https://feedback.example.test";
    private static final String SECRET = "a".repeat(64);
    private static final String FOREIGN_SECRET = "b".repeat(64);

    static void run(Instrumentation test) throws Exception {
        Context context = test.getTargetContext();
        var localDraft = context.getSharedPreferences("feedback", Context.MODE_PRIVATE);
        check(context.getString(R.string.feedback_origin).isEmpty(), "device test requires an unconfigured build");
        check(localDraft.getAll().isEmpty(), "device test requires a fresh feedback store");
        var appearance = context.getSharedPreferences("appearance", Context.MODE_PRIVATE);
        String previousAppearance = appearance.getString("mode", null);
        appearance.edit().putString("mode", MainActivity.Appearance.LIGHT.name()).commit();
        var original = (MainActivity) test.startActivitySync(new Intent(context, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        MainActivity activity = original;
        try {
            test.runOnMainSync(() -> editorAndBack(original));
            var monitor = test.addMonitor(MainActivity.class.getName(), null, false);
            try {
                test.runOnMainSync(() -> original.setAppearance(MainActivity.Appearance.DARK));
                var recreated = (MainActivity) monitor.waitForActivityWithTimeout(5_000);
                check(recreated != null && recreated != original, "theme change did not recreate the app");
                activity = recreated;
                test.runOnMainSync(() -> darkEditor(recreated));
            } finally {
                test.removeMonitor(monitor);
            }
            verifyRetry(test, activity);
        } finally {
            localDraft.edit().clear().commit();
            appearance.edit().putString("mode", previousAppearance).commit();
            test.runOnMainSync(activity::finish);
        }
    }

    private static void editorAndBack(MainActivity activity) {
        View root = activity.findViewById(android.R.id.content);
        activity.switchTab(MainActivity.Tab.SETTINGS);
        openFeedback(root);
        check("feedback".equals(activity.page), "settings did not open the feedback page");
        EditText editor = (EditText) find(root, view -> view instanceof EditText);
        check("请编辑您使用本应用的意见和建议，我会尽快更新".contentEquals(editor.getHint()), "wrong hint");
        check(!label(root, "发送").isEnabled(), "empty editor can send");
        editor.setText(BODY);
        check(label(root, "发送").performClick(), "send could not be activated");
        label(root, "反馈发送暂未开通，草稿已保留。");
        activity.onBackPressed();
        check("settings".equals(activity.page), "back did not return to settings");
        openFeedback(root);
        check(BODY.contentEquals(((EditText) find(root, view -> view instanceof EditText)).getText()),
                "reopening the editor changed the draft");
    }

    private static void openFeedback(View root) {
        View entry = label(root, "反馈");
        while (!entry.isClickable() && entry.getParent() instanceof View parent) entry = parent;
        check(entry.performClick(), "feedback entry could not be activated");
    }

    private static void darkEditor(MainActivity activity) {
        check("feedback".equals(activity.page), "activity recreation did not restore the feedback page");
        var ui = new Ui(activity);
        View root = activity.findViewById(android.R.id.content);
        EditText editor = (EditText) find(root, view -> view instanceof EditText);
        check(BODY.contentEquals(editor.getText()), "activity recreation changed the draft");
        TextView status = (TextView) label(root, "反馈发送暂未开通，草稿已保留。");
        check(ui.dark && editor.getCurrentTextColor() == ui.ink && status.getCurrentTextColor() == ui.muted,
                "feedback editor does not use the dark theme colors");
    }

    private static void verifyRetry(Instrumentation test, MainActivity activity) throws Exception {
        var store = activity.getSharedPreferences("feedback-fixture", Context.MODE_PRIVATE);
        store.edit().clear().commit();
        var directory = Files.createTempDirectory(activity.getCacheDir().toPath(), "feedback-fixture");
        var vault = new FeedbackSessionVault(directory.toFile(), ORIGIN);
        AtomicReference<String> key = new AtomicReference<>();
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger checks = new AtomicInteger();
        CountDownLatch began = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        var gateway = new FeedbackGateway(ORIGIN, (endpoint, secret, id, body) -> {
            check(ORIGIN.equals(endpoint.getScheme() + "://" + endpoint.getAuthority()), "wrong gateway origin");
            switch (endpoint.getPath()) {
                case "/v1/apps/fittee/auth/start" -> {
                    check(secret == null && id == null && body == null, "auth start sent credentials or a body");
                    return login();
                }
                case "/v1/apps/fittee/auth/session" -> {
                    check(id == null && body == null, "auth session sent a submission or a body");
                    if (FOREIGN_SECRET.equals(secret)) return response(401, "{}");
                    check(SECRET.equals(secret), "session check lost the credential");
                    return checks.incrementAndGet() == 1 ? response(202, "{}") : response(200, "{\"expiresIn\":3600}");
                }
                case "/v1/apps/fittee/feedback" -> {
                    check(SECRET.equals(secret) && id.matches("[0-9a-f]{32}"), "wrong feedback credential or ID");
                    try {
                        var data = Backup.object(Backup.utf8(body));
                        check(data.length() == 1 && BODY.equals(data.getString("body")), "feedback body or fields were altered");
                    } catch (Exception error) {
                        throw new AssertionError(error);
                    }
                    int attempt = posts.incrementAndGet();
                    if (attempt == 1) {
                        key.set(id);
                        began.countDown();
                        try { await(release); } catch (InterruptedException error) { throw new IOException(error); }
                        return receipt(422, id, "rejected");
                    }
                    if (attempt == 2) {
                        check(!id.equals(key.getAndSet(id)), "rejected operation was resent with a terminal ID");
                        throw new IOException("fixture lost the 201 receipt");
                    }
                    check(key.get().equals(id), "retry changed the idempotency key");
                    return switch (attempt) {
                        case 3 -> response(401, "{}");
                        case 4 -> receipt(409, id, "wrong_account");
                        case 5 -> receipt(200, "f".repeat(32), "sent");
                        default -> receipt(200, id, "sent");
                    };
                }
                default -> throw new AssertionError("unexpected feedback path: " + endpoint);
            }
        });
        var feedback = new Feedback(store, gateway, vault);
        try {
            feedback.saveDraft(BODY);
            check(Feedback.validBody("🚴".repeat(4096)) && !Feedback.validBody("🚴".repeat(4097)),
                    "feedback limit is not measured in UTF-8 bytes");
            check(posts.get() == 0, "editing sent feedback");
            vault.save(new Feedback.Session(FOREIGN_SECRET, System.currentTimeMillis() + 60_000, false));
            press(feedback);
            check(feedback.state() == Feedback.State.AUTH_REQUIRED && posts.get() == 0 && BODY.equals(feedback.draft()),
                    "cross-app authorization did not keep the draft");
            authorize(feedback, posts, true);
            var otherOriginVault = new FeedbackSessionVault(directory.toFile(), "https://other.example.test");
            check(otherOriginVault.load() == null && vault.load() != null, "secure feedback session is not bound to the gateway");
            page(test, activity, feedback, root -> check(label(root, "发送").performClick(), "could not send draft"));
            try {
                await(began);
                check(feedback.state() == Feedback.State.SENDING, "sending state missing");
                page(test, activity, feedback, root -> check(!label(root, "发送中…").isEnabled(),
                        "send button still enabled during the request"));
                feedback.send();
                check(posts.get() == 1, "multiple sends ran together");
            } finally {
                release.countDown();
            }
            finish(feedback);
            check(feedback.state() == Feedback.State.FAILED && BODY.equals(feedback.draft()), "rejection lost the draft");
            check(!feedback.draftLocked(), "definitive rejection left the draft locked");
            page(test, activity, feedback, root -> {
                label(root, "发送失败，草稿已保留。");
                check(label(root, "重试").performClick(), "could not retry after rejection");
            });
            finish(feedback);
            var reopened = new Feedback(store, gateway, new FeedbackSessionVault(directory.toFile(), ORIGIN));
            check(reopened.state() == Feedback.State.UNKNOWN && BODY.equals(reopened.draft()), "pending send did not survive reopen");
            page(test, activity, reopened, root -> {
                label(root, "发送结果待确认，草稿已保留。");
                check(label(root, "重试").performClick(), "could not check pending send");
            });
            finish(reopened);
            check(reopened.state() == Feedback.State.AUTH_REQUIRED && BODY.equals(reopened.draft()) && reopened.draftLocked(),
                    "expired session lost an earlier pending send");
            authorize(reopened, posts, false);
            press(reopened);
            check(reopened.state() == Feedback.State.WRONG_ACCOUNT && reopened.draftLocked(), "wrong account cleared a pending send");
            authorize(reopened, posts, false);
            press(reopened);
            check(reopened.state() == Feedback.State.UNKNOWN && BODY.equals(reopened.draft()), "wrong receipt ID cleared a pending send");
            page(test, activity, reopened, root -> check(label(root, "重试").performClick(), "could not retry again"));
            finish(reopened);
            check(posts.get() == 6 && reopened.state() == Feedback.State.SENT && reopened.draft().isEmpty(),
                    "confirmed send did not clear the draft");
            page(test, activity, reopened, root -> {
                label(root, "已发送");
                check(!label(root, "发送").isEnabled(), "send enabled after clearing the draft");
            });
            reopened.send();
            check(posts.get() == 6, "an already sent draft could be submitted again");
        } finally {
            store.edit().clear().commit();
            vault.save(null);
            Files.deleteIfExists(directory);
        }
    }

    private static FeedbackGateway.Response login() {
        String callback = "https%3A%2F%2Ffeedback.example.test%2Fv1%2Fauth%2Fgithub";
        String url = "https://github.com/login/oauth/authorize?redirect_uri=" + callback
                + "&state=fittee." + "c".repeat(64) + "&code_challenge_method=S256&code_challenge=" + "A".repeat(43);
        return response(201, "{\"secret\":\"" + SECRET + "\",\"authorizationUrl\":\"" + url + "\",\"expiresIn\":600}");
    }

    private static FeedbackGateway.Response receipt(int code, String id, String status) {
        return response(code, "{\"submissionId\":\"" + id + "\",\"status\":\"" + status + "\"}");
    }

    private static FeedbackGateway.Response response(int code, String body) {
        return new FeedbackGateway.Response(code, body.getBytes(StandardCharsets.UTF_8));
    }

    private static void authorize(Feedback feedback, AtomicInteger posts, boolean wait) throws InterruptedException {
        int before = posts.get();
        press(feedback);
        check(feedback.state() == Feedback.State.AUTH_WAITING
                && URI.create("https://github.com/login/oauth/authorize").getHost().equals(feedback.takeAuthorization().getHost()),
                "authorization did not produce a browser link");
        press(feedback);
        if (wait) {
            check(feedback.state() == Feedback.State.AUTH_WAITING, "pending authorization was treated as complete");
            press(feedback);
        }
        check(feedback.state() == Feedback.State.AUTH_READY && posts.get() == before,
                "checking authorization sent a comment or failed to authorize");
    }

    private static void press(Feedback feedback) throws InterruptedException {
        feedback.send();
        finish(feedback);
    }

    private static void page(Instrumentation test, MainActivity activity, Feedback feedback, Consumer<View> check) {
        test.runOnMainSync(() -> {
            new FeedbackPage(activity, new Ui(activity), feedback).show(activity.settings::show);
            check.accept(activity.findViewById(android.R.id.content));
        });
    }

    private static void finish(Feedback feedback) throws InterruptedException {
        CountDownLatch completed = new CountDownLatch(1);
        feedback.whenFinished(completed::countDown);
        await(completed);
    }

    private static void await(CountDownLatch latch) throws InterruptedException {
        check(latch.await(5, TimeUnit.SECONDS), "fixture timed out");
    }

    private static View label(View root, String text) {
        return find(root, view -> view instanceof TextView label && text.contentEquals(label.getText()));
    }

    private static View find(View root, Predicate<View> test) {
        var views = new java.util.ArrayDeque<View>();
        views.add(root);
        while (!views.isEmpty()) {
            View view = views.remove();
            if (test.test(view)) return view;
            if (view instanceof ViewGroup group) {
                for (int i = 0; i < group.getChildCount(); i++) views.add(group.getChildAt(i));
            }
        }
        throw new AssertionError("feedback control missing");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
