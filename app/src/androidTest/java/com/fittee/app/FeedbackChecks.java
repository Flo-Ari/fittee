package com.fittee.app;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Predicate;

final class FeedbackChecks {
    private static final String BODY = "  建议 🚴\n\n第二行\t \n";
    private static final String ORIGIN = "https://feedback.example.test";

    static void run(Instrumentation test) throws Exception {
        Context context = test.getTargetContext();
        var localDraft = context.getSharedPreferences("feedback", Context.MODE_PRIVATE);
        check(context.getString(R.string.feedback_origin).isEmpty(), "device test requires an unconfigured build");
        check(localDraft.getAll().isEmpty(), "device test requires a fresh feedback store");
        var appearance = context.getSharedPreferences("appearance", Context.MODE_PRIVATE);
        String previousAppearance = appearance.getString("mode", null);
        appearance.edit().putString("mode", LegacyActivity.Appearance.LIGHT.name()).commit();
        var original = (LegacyActivity) test.startActivitySync(new Intent(context, LegacyActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        LegacyActivity activity = original;
        try {
            test.runOnMainSync(() -> editorAndBack(original));
            var monitor = test.addMonitor(LegacyActivity.class.getName(), null, false);
            try {
                test.runOnMainSync(() -> original.setAppearance(LegacyActivity.Appearance.DARK));
                var recreated = (LegacyActivity) monitor.waitForActivityWithTimeout(5_000);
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

    private static void editorAndBack(LegacyActivity activity) {
        View root = activity.findViewById(android.R.id.content);
        activity.switchTab(LegacyActivity.Tab.SETTINGS);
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

    private static void darkEditor(LegacyActivity activity) {
        check("feedback".equals(activity.page), "activity recreation did not restore the feedback page");
        var ui = new Ui(activity);
        View root = activity.findViewById(android.R.id.content);
        EditText editor = (EditText) find(root, view -> view instanceof EditText);
        check(BODY.contentEquals(editor.getText()), "activity recreation changed the draft");
        TextView status = (TextView) label(root, "反馈发送暂未开通，草稿已保留。");
        check(ui.dark && editor.getCurrentTextColor() == ui.ink && status.getCurrentTextColor() == ui.muted,
                "feedback editor does not use the dark theme colors");
    }

    private static void verifyRetry(Instrumentation test, LegacyActivity activity) throws InterruptedException {
        var store = activity.getSharedPreferences("feedback-fixture", Context.MODE_PRIVATE);
        store.edit().clear().commit();
        AtomicReference<String> key = new AtomicReference<>();
        AtomicInteger posts = new AtomicInteger();
        CountDownLatch began = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        var gateway = new FeedbackGateway(ORIGIN, (endpoint, id, body) -> {
            check((ORIGIN + "/v1/apps/fittee/feedback").equals(endpoint.toString()), "wrong gateway route");
            check(id.matches("[0-9a-f]{32}"), "invalid feedback ID");
            try {
                var data = Backup.object(Backup.utf8(body));
                check(data.length() == 1 && BODY.equals(data.getString("body")), "feedback body or fields were altered");
            } catch (Exception error) {
                throw new AssertionError(error);
            }
            int attempt = posts.incrementAndGet();
            switch (attempt) {
                case 1 -> {
                    key.set(id);
                    began.countDown();
                    try { await(release); } catch (InterruptedException error) { throw new IOException(error); }
                    return receipt(422, id, "rejected");
                }
                case 2 -> {
                    check(id.equals(key.get()), "unchanged rejected draft used a different ID");
                    return receipt(422, id, "rejected");
                }
                case 3 -> {
                    check(!id.equals(key.getAndSet(id)), "edited draft reused a rejected ID");
                    throw new IOException("fixture lost the 201 receipt");
                }
                case 4 -> {
                    check(id.equals(key.get()), "retry changed the pending ID");
                    return receipt(200, "f".repeat(32), "sent");
                }
                case 5 -> {
                    check(id.equals(key.get()), "matching replay used a different ID");
                    return receipt(200, id, "sent");
                }
                default -> throw new AssertionError("unexpected feedback submission");
            }
        });
        var feedback = new Feedback(store, gateway);
        try {
            feedback.saveDraft(BODY);
            check(Feedback.validBody("🚴".repeat(4096)) && !Feedback.validBody("🚴".repeat(4097)),
                    "feedback limit is not measured in UTF-8 bytes");
            check(!Feedback.validBody("\u00a0\ufeff"), "invisible whitespace can be sent");
            check(posts.get() == 0, "editing sent feedback");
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
            page(test, activity, feedback, root -> {
                EditText editor = (EditText) find(root, view -> view instanceof EditText);
                editor.setText(BODY + "续");
                editor.setText(BODY);
                check(label(root, "发送").performClick(), "could not send a revised draft");
            });
            finish(feedback);
            var reopened = new Feedback(store, gateway);
            check(reopened.state() == Feedback.State.UNKNOWN && BODY.equals(reopened.draft()), "pending send did not survive reopen");
            page(test, activity, reopened, root -> {
                label(root, "发送结果待确认，草稿已保留。");
                check(label(root, "重试").performClick(), "could not check pending send");
            });
            finish(reopened);
            check(reopened.state() == Feedback.State.UNKNOWN && BODY.equals(reopened.draft()), "wrong receipt ID cleared a pending send");
            page(test, activity, reopened, root -> check(label(root, "重试").performClick(), "could not retry again"));
            finish(reopened);
            check(posts.get() == 5 && reopened.state() == Feedback.State.SENT && reopened.draft().isEmpty(),
                    "confirmed send did not clear the draft");
            page(test, activity, reopened, root -> {
                label(root, "已发送");
                check(!label(root, "发送").isEnabled(), "send enabled after clearing the draft");
            });
            reopened.send();
            check(posts.get() == 5, "an already sent draft could be submitted again");
        } finally {
            store.edit().clear().commit();
        }
    }

    private static FeedbackGateway.Response receipt(int code, String id, String status) {
        String json = "{\"submissionId\":\"" + id + "\",\"status\":\"" + status + "\"}";
        return new FeedbackGateway.Response(code, json.getBytes(StandardCharsets.UTF_8));
    }

    private static void page(Instrumentation test, LegacyActivity activity, Feedback feedback, Consumer<View> check) {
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
