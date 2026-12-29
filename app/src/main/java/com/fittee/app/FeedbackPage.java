package com.fittee.app;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.TextView;

final class FeedbackPage {
    private static final String HINT = "请编辑您使用本应用的意见和建议，我会尽快更新";
    private final MainActivity app;
    private final Ui ui;
    private final Feedback feedback;
    private EditText editor;
    private TextView send;
    private TextView reauthorize;
    private TextView status;

    FeedbackPage(MainActivity app, Ui ui, Feedback feedback) {
        this.app = app;
        this.ui = ui;
        this.feedback = feedback;
    }

    void show(Runnable back) {
        app.screen("feedback", "反馈", null, back, body -> {
            int type = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES;
            editor = ui.field(HINT, feedback.draft(), type, Integer.MAX_VALUE);
            editor.setSingleLine(false);
            editor.setGravity(Gravity.TOP | Gravity.START);
            editor.setMinLines(6);
            editor.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI);
            editor.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
            ui.pad(editor, 13, 12);
            body.addView(editor);
            ui.gap(body, 12);
            send = ui.button("发送", true, () -> {
                app.hideKeyboard();
                feedback.send();
                refresh();
            });
            body.addView(send);
            reauthorize = ui.button("重新授权", false, () -> {
                feedback.restartAuthorization();
                refresh();
            });
            body.addView(reauthorize);
            status = ui.text("", 14, ui.muted, false);
            status.setPadding(0, ui.dp(8), 0, 0);
            status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            body.addView(status);
            ui.watch(editor, text -> {
                feedback.saveDraft(text);
                refresh();
            });
            refresh();
            editor.post(this::openAuthorization);
        });
    }

    private void refresh() {
        Feedback.State state = feedback.state();
        boolean sending = state == Feedback.State.SENDING;
        boolean retry = switch (state) {
            case FAILED, UNKNOWN, SAVE_FAILED, AUTH_FAILED -> true;
            default -> false;
        };
        editor.setEnabled(!feedback.draftLocked());
        if (!editor.getText().toString().equals(feedback.draft())) editor.setText(feedback.draft());
        String text = editor.getText().toString();
        boolean validBody = Feedback.validBody(text);
        send.setEnabled(!sending && validBody);
        send.setAlpha(send.isEnabled() ? 1f : 0.5f);
        send.setText(switch (state) {
            case SENDING -> "发送中…";
            case AUTH_WAITING -> "检查授权";
            case AUTH_REQUIRED, WRONG_ACCOUNT -> "重新授权";
            default -> retry ? "重试" : "发送";
        });
        reauthorize.setVisibility(state == Feedback.State.AUTH_WAITING ? View.VISIBLE : View.GONE);
        reauthorize.setEnabled(validBody);
        String message = !text.isBlank() && !validBody ? "反馈正文须为 16 KiB 以内的 UTF-8 文本。" : switch (state) {
            case UNAVAILABLE -> "反馈发送暂未开通，草稿已保留。";
            case FAILED -> "发送失败，草稿已保留。";
            case UNKNOWN -> "发送结果待确认，草稿已保留。";
            case SAVE_FAILED -> "暂时无法保存发送状态，请重试。";
            case SENT -> "已发送";
            case AUTH_WAITING -> "请完成 GitHub 授权后返回。";
            case AUTH_READY -> "GitHub 授权已完成。";
            case AUTH_REQUIRED -> "GitHub 授权已失效，草稿已保留。";
            case AUTH_FAILED -> "暂时无法完成 GitHub 授权，草稿已保留。";
            case WRONG_ACCOUNT -> "请用首次发送时的 GitHub 账号重新授权。";
            default -> "";
        };
        status.setText(message);
        status.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
        if (sending) feedback.whenFinished(() -> editor.post(() -> {
            if (!app.isDestroyed() && editor.isAttachedToWindow()) {
                refresh();
                openAuthorization();
            }
        }));
    }

    private void openAuthorization() {
        if (app.isDestroyed() || !editor.isAttachedToWindow()) return;
        var url = feedback.takeAuthorization();
        if (url == null) return;
        try {
            app.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url.toASCIIString()))
                    .addCategory(Intent.CATEGORY_BROWSABLE));
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            app.toast("无法打开浏览器，请重试授权。");
        }
    }
}
