package com.fgsy472.panicuninstall;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * 全屏拦截页面：借鉴游龙安全护盾风险评估弹窗的功能与交互设计
 * （醒目警告、风险分与命中信号逐条列出、放行/白名单/处置多选），
 * 本项目自有代码实现，未复制其代码。
 *
 * 触发（1.6.0）：自动拦截开启时任意第三方应用到前台/新装即拦截
 * （自身、用户白名单、本会话放行、系统关键应用除外）；关闭自动拦截后
 * 仅风险分达阈值拦截。安全扫描也可手动打开。
 * 操作：立即卸载（失败将冻结）/ 冻结应用 / 本次放行 / 加入白名单 / 关闭。
 * 标题按风险区分：达阈值为「高风险应用已被拦截」，否则「第三方应用已被拦截」。
 */
public class InterceptActivity extends Activity {
    public static final String EXTRA_PKG = "pkg";
    public static final String EXTRA_SOURCE = "source";
    public static final String EXTRA_SCORE = "score";

    private String pkg;
    private String source;
    private int score;
    private boolean glass;
    private boolean choiceLogged = false;
    private TextView detailText;
    private TextView titleText;
    private TextView iconText;
    private Button uninstallButton;
    private Button freezeButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        pkg = getIntent().getStringExtra(EXTRA_PKG);
        source = getIntent().getStringExtra(EXTRA_SOURCE);
        if (source == null) source = "拦截";
        score = getIntent().getIntExtra(EXTRA_SCORE, 0);
        glass = Prefs.liquidGlassEnabled(this);
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        }
        setTitle(titleForScore(score));

        String reason = Whitelist.protectedReason(this, pkg);
        buildUi(reason);
        InterceptStore.markIntercepted(pkg);
        InterceptStore.addRecord(this, pkg, score, source + "触发拦截，等待选择");
        LogStore.append(this, "拦截", pkg,
                "拦截页已显示（来源：" + source + "，风险分 " + score + "）");

        // 后台重新评估，刷新风险分与命中信号（避免用过期分数误导）
        new Thread(() -> {
            RiskScanner.RiskApp risk = RiskScanner.evaluatePackage(this, pkg);
            runOnUiThread(() -> {
                if (isFinishing()) return;
                score = risk.score;
                detailText.setText(detailBody(risk));
                titleText.setText(titleForScore(score));
                iconText.setText(score >= Prefs.interceptThreshold(this) ? "⚠" : "🛡");
                setTitle(titleForScore(score));
            });
        }).start();
    }

    private String detailBody(RiskScanner.RiskApp risk) {
        StringBuilder sb = new StringBuilder();
        sb.append("应用：").append(risk.label).append("\n");
        sb.append("包名：").append(risk.pkg).append("\n");
        sb.append("风险分：").append(risk.score).append("（").append(risk.level())
                .append("，高风险阈值 ").append(Prefs.interceptThreshold(this)).append("）\n");
        sb.append("触发来源：").append(source).append("\n\n命中风险信号：\n");
        if (risk.signals.isEmpty()) {
            sb.append("· 未发现明显风险信号\n");
        } else {
            for (String signal : risk.signals) sb.append("· ").append(signal).append("\n");
        }
        if (Uninstaller.hasActiveDeviceAdmin(this, pkg)) {
            sb.append("\n警告：该应用已激活设备管理员，可能卸载失败，失败将自动冻结。\n");
        }
        sb.append("\n评分是启发式提示，不等于判定病毒。确认是你信任的应用可本次放行，或加入白名单永久放行。");
        return sb.toString();
    }

    private void buildUi(String protectedReason) {
        float density = getResources().getDisplayMetrics().density;
        int pad = (int) (20 * density);

        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);

        TextView icon = new TextView(this);
        iconText = icon;
        icon.setText(score >= Prefs.interceptThreshold(this) ? "⚠" : "🛡");
        icon.setTextSize(56);
        icon.setGravity(Gravity.CENTER);
        root.addView(icon);

        TextView title = new TextView(this);
        titleText = title;
        title.setText(titleForScore(score));
        title.setTextSize(24);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText(Whitelist.appLabel(this, pkg) + "\n" + pkg);
        subtitle.setTextSize(16);
        subtitle.setGravity(Gravity.CENTER);
        subtitle.setPadding(0, pad / 2, 0, pad / 2);
        root.addView(subtitle);

        detailText = new TextView(this);
        detailText.setTextSize(15);
        detailText.setPadding(pad / 2, pad / 2, pad / 2, pad / 2);
        detailText.setText("正在评估风险…\n包名：" + pkg + "\n触发来源：" + source);
        root.addView(detailText);

        if (protectedReason != null) {
            TextView note = new TextView(this);
            note.setText("该应用受白名单保护（" + protectedReason + "），不会被卸载或冻结。");
            note.setTextSize(15);
            note.setPadding(0, pad / 2, 0, pad / 2);
            root.addView(note);
        }

        uninstallButton = addButton(root, "立即卸载（失败将冻结）", v -> {
            logChoice("选择立即卸载");
            setButtonsEnabled(false);
            Uninstaller.uninstall(this, pkg, "拦截页处置", (result, detail) ->
                    runOnUiThread(() -> {
                        Trigger.toast(this, Trigger.resultText(result, pkg));
                        finish();
                    }));
        });
        freezeButton = addButton(root, "冻结应用", v -> {
            logChoice("选择冻结应用");
            setButtonsEnabled(false);
            Uninstaller.freezeOnly(this, pkg, "拦截页冻结", (result, detail) ->
                    runOnUiThread(() -> {
                        Trigger.toast(this, detail);
                        if (result == Uninstaller.RESULT_FROZEN) {
                            finish();
                        } else {
                            setButtonsEnabled(true);
                        }
                    }));
        });
        if (protectedReason != null) {
            uninstallButton.setEnabled(false);
            freezeButton.setEnabled(false);
        }
        addButton(root, "本次放行", v -> {
            InterceptStore.allowSession(pkg);
            logChoice("本次放行（本会话不再拦截）");
            finish();
        });
        addButton(root, "加入白名单", v -> {
            InterceptStore.addWhitelisted(this, pkg);
            logChoice("加入白名单（永久放行，永不拦截/处置）");
            Trigger.toast(this, "已加入白名单：" + Whitelist.appLabel(this, pkg));
            finish();
        });
        addButton(root, "关闭", v -> {
            logChoice("关闭拦截页（未处置）");
            finish();
        });

        if (glass) {
            scroll.setBackground(Glass.background());
            Glass.styleDynamic(root, density);
            detailText.setBackground(Glass.card(density));
            icon.setTextColor(0xFFFFD54F);
            title.setTextColor(Color.WHITE);
        } else {
            scroll.setBackgroundColor(Color.WHITE);
            icon.setTextColor(0xFFC62828);
            title.setTextColor(0xFFC62828);
            subtitle.setTextColor(0xFF212121);
            detailText.setTextColor(0xFF212121);
            GradientDrawable card = new GradientDrawable();
            card.setColor(0xFFFFEBEE);
            card.setCornerRadius(16 * density);
            card.setStroke(Math.max(1, (int) density), 0xFFEF9A9A);
            detailText.setBackground(card);
            stylePlainButtons(root, density);
        }
        setContentView(scroll);
    }

    private String titleForScore(int value) {
        return value >= Prefs.interceptThreshold(this)
                ? "高风险应用已被拦截" : "第三方应用已被拦截";
    }

    private Button addButton(LinearLayout root, String text,
                             android.view.View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextSize(16);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = (int) (10 * getResources().getDisplayMetrics().density);
        button.setLayoutParams(params);
        button.setOnClickListener(listener);
        root.addView(button);
        return button;
    }

    /** 非玻璃风格：红白警告按钮（处置类红色、放行类灰色由文案区分，保持可读）。 */
    private void stylePlainButtons(LinearLayout root, float density) {
        for (int i = 0; i < root.getChildCount(); i++) {
            if (root.getChildAt(i) instanceof Button) {
                Button b = (Button) root.getChildAt(i);
                boolean danger = b.getText().toString().contains("卸载")
                        || b.getText().toString().contains("冻结");
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(danger ? 0xFFC62828 : 0xFFEEEEEE);
                bg.setCornerRadius(12 * density);
                b.setBackground(bg);
                b.setTextColor(danger ? Color.WHITE : 0xFF212121);
                b.setAllCaps(false);
            }
        }
    }

    private void setButtonsEnabled(boolean enabled) {
        if (uninstallButton != null) uninstallButton.setEnabled(enabled);
        if (freezeButton != null) freezeButton.setEnabled(enabled);
    }

    private void logChoice(String choice) {
        if (choiceLogged) return;
        choiceLogged = true;
        InterceptStore.addRecord(this, pkg, score, choice);
        LogStore.append(this, "拦截", pkg, choice + "（风险分 " + score + "）");
    }

    @Override
    public void onBackPressed() {
        logChoice("返回键关闭拦截页（未处置）");
        super.onBackPressed();
    }
}
