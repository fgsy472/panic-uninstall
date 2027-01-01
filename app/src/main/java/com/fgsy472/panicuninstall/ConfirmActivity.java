package com.fgsy472.panicuninstall;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 倒计时确认界面：3 秒内可取消，结束或点「立即卸载」才执行。 */
public class ConfirmActivity extends Activity {
    public static final String EXTRA_PKG = "pkg";
    public static final String EXTRA_TRIGGER = "trigger";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView countdownText;
    private String pkg;
    private String trigger;
    private int secondsLeft = 3;
    private boolean done = false;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (done) return;
            if (secondsLeft <= 0) {
                execute();
                return;
            }
            countdownText.setText(secondsLeft + " 秒后自动卸载，点「取消」可阻止");
            secondsLeft--;
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        pkg = getIntent().getStringExtra(EXTRA_PKG);
        trigger = getIntent().getStringExtra(EXTRA_TRIGGER);
        if (trigger == null) trigger = "触发";
        setTitle("紧急卸载确认");

        // 再次校验白名单，防止目标在倒计时期间变化
        String reason = Whitelist.protectedReason(this, pkg);
        if (reason != null) {
            LogStore.append(this, trigger, pkg, "确认界面拦截：" + reason);
            Trigger.toast(this, "紧急卸载：" + reason + "，未卸载");
            finish();
            return;
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("将要卸载：\n" + Whitelist.appLabel(this, pkg) + "\n" + pkg);
        title.setTextSize(17);
        root.addView(title);

        if (Uninstaller.hasActiveDeviceAdmin(this, pkg)) {
            LogStore.append(this, trigger, pkg,
                    "确认界面检测到目标已激活设备管理员");
            TextView warn = new TextView(this);
            warn.setText("警告：该应用已激活设备管理员，可能卸载失败，失败将自动冻结它。");
            warn.setTextSize(15);
            warn.setPadding(0, pad / 2, 0, 0);
            root.addView(warn);
        }

        countdownText = new TextView(this);
        countdownText.setTextSize(15);
        countdownText.setPadding(0, pad / 2, 0, pad / 2);
        root.addView(countdownText);

        Button cancel = new Button(this);
        cancel.setText("取消");
        cancel.setOnClickListener(v -> {
            done = true;
            handler.removeCallbacks(tick);
            LogStore.append(this, trigger, pkg, "用户在倒计时内取消");
            finish();
        });
        root.addView(cancel);

        Button now = new Button(this);
        now.setText("立即卸载（失败将冻结）");
        now.setOnClickListener(v -> execute());
        root.addView(now);

        if (Prefs.liquidGlassEnabled(this)) {
            android.widget.FrameLayout frame = new android.widget.FrameLayout(this);
            frame.setBackground(Glass.background());
            frame.setPadding(pad, pad, pad, pad);
            frame.addView(root);
            setContentView(frame);
            Glass.applyConfirm(this, root);
        } else {
            setContentView(root);
        }
        handler.post(tick);
    }

    private void execute() {
        if (done) return;
        done = true;
        handler.removeCallbacks(tick);
        Uninstaller.uninstall(this, pkg, trigger, (result, detail) ->
                Trigger.toast(this, Trigger.resultText(result, pkg)));
        finish();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(tick);
        super.onDestroy();
    }
}
