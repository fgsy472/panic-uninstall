package com.fgsy472.panicuninstall;

import android.app.Activity;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 白名单管理（1.6.0）：列出已安装第三方应用，开关加入/移出白名单。
 * 白名单中的应用永不自动拦截、永不被卸载/冻结（与系统白名单同级保护）。
 * 已加白置顶，其余按名称排序；顶部搜索框按名称/包名过滤。
 * 液态玻璃开启时玻璃风格，关闭时简洁风格。
 */
public class WhitelistActivity extends Activity {
    private static final class AppItem {
        final String pkg;
        final String label;
        final Drawable icon;
        boolean whitelisted;

        AppItem(String pkg, String label, Drawable icon, boolean whitelisted) {
            this.pkg = pkg;
            this.label = label;
            this.icon = icon;
            this.whitelisted = whitelisted;
        }
    }

    private final List<AppItem> apps = new ArrayList<>();
    private LinearLayout listContainer;
    private TextView summaryText;
    private EditText searchBox;
    private boolean glass;
    private float density;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setTitle("白名单管理");
        glass = Prefs.liquidGlassEnabled(this);
        density = getResources().getDisplayMetrics().density;
        int pad = (int) (20 * density);

        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);

        TextView title = new TextView(this);
        title.setText("白名单管理");
        title.setTextSize(24);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        root.addView(title);

        TextView hint = new TextView(this);
        hint.setText("打开开关把应用加入白名单：白名单中的应用永不自动拦截、"
                + "永不被卸载或冻结。关闭开关移出后，下次打开该应用会重新拦截。"
                + "安全护盾自身与系统关键应用始终受保护，不在此列表中。");
        hint.setTextSize(14);
        hint.setPadding(0, pad / 2, 0, pad / 2);
        root.addView(hint);

        summaryText = new TextView(this);
        summaryText.setTextSize(14);
        summaryText.setText("正在加载第三方应用…");
        root.addView(summaryText);

        searchBox = new EditText(this);
        searchBox.setHint("搜索应用名称或包名");
        searchBox.setSingleLine(true);
        LinearLayout.LayoutParams searchParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        searchParams.topMargin = (int) (10 * density);
        searchBox.setLayoutParams(searchParams);
        searchBox.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { renderList(); }
        });
        root.addView(searchBox);

        listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(listContainer);

        if (glass) {
            scroll.setBackground(Glass.background());
            Glass.styleDynamic(root, density);
            searchBox.setTextColor(Color.WHITE);
            searchBox.setHintTextColor(0xB3FFFFFF);
            searchBox.setBackground(Glass.card(density));
            int p = (int) (12 * density);
            searchBox.setPadding(p, p, p, p);
        }
        setContentView(scroll);
        loadApps();
    }

    private void loadApps() {
        new Thread(() -> {
            List<AppItem> loaded = new ArrayList<>();
            try {
                PackageManager pm = getPackageManager();
                List<String> whitelist = InterceptStore.whitelist(this);
                for (ApplicationInfo info : pm.getInstalledApplications(0)) {
                    if ((info.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                            || (info.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0) {
                        continue;
                    }
                    if (getPackageName().equals(info.packageName)) continue;
                    CharSequence label = pm.getApplicationLabel(info);
                    Drawable icon = null;
                    try {
                        icon = pm.getApplicationIcon(info);
                    } catch (Exception ignored) {}
                    loaded.add(new AppItem(info.packageName,
                            label != null ? label.toString() : info.packageName,
                            icon, whitelist.contains(info.packageName)));
                }
            } catch (Exception ignored) {}
            sortApps(loaded);
            runOnUiThread(() -> {
                if (isFinishing()) return;
                apps.clear();
                apps.addAll(loaded);
                renderList();
            });
        }).start();
    }

    private void sortApps(List<AppItem> list) {
        Collections.sort(list, (a, b) -> {
            if (a.whitelisted != b.whitelisted) return a.whitelisted ? -1 : 1;
            return a.label.compareToIgnoreCase(b.label);
        });
    }

    private void renderList() {
        if (listContainer == null) return;
        String query = searchBox.getText() == null
                ? "" : searchBox.getText().toString().trim().toLowerCase(Locale.ROOT);
        int whitelistedCount = 0;
        for (AppItem app : apps) if (app.whitelisted) whitelistedCount++;
        summaryText.setText("第三方应用 " + apps.size() + " 个，已加白名单 "
                + whitelistedCount + " 个（已加白置顶）");
        listContainer.removeAllViews();
        int shown = 0;
        for (AppItem app : apps) {
            if (!query.isEmpty()
                    && !app.label.toLowerCase(Locale.ROOT).contains(query)
                    && !app.pkg.toLowerCase(Locale.ROOT).contains(query)) {
                continue;
            }
            shown++;
            listContainer.addView(buildRow(app));
        }
        if (shown == 0) {
            TextView empty = new TextView(this);
            empty.setText(apps.isEmpty() ? "未找到第三方应用" : "没有匹配的应用");
            empty.setTextSize(14);
            empty.setPadding(0, (int) (12 * density), 0, 0);
            if (glass) Glass.styleDynamic(empty, density);
            listContainer.addView(empty);
        }
    }

    private LinearLayout buildRow(AppItem app) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int pad = (int) (10 * density);
        row.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rowParams.topMargin = (int) (8 * density);
        row.setLayoutParams(rowParams);
        if (glass) row.setBackground(Glass.card(density));

        ImageView icon = new ImageView(this);
        int iconSize = (int) (40 * density);
        icon.setLayoutParams(new LinearLayout.LayoutParams(iconSize, iconSize));
        if (app.icon != null) icon.setImageDrawable(app.icon);
        row.addView(icon);

        TextView label = new TextView(this);
        label.setText(app.label + "\n" + app.pkg);
        label.setTextSize(14);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        labelParams.leftMargin = pad;
        label.setLayoutParams(labelParams);
        if (glass) label.setTextColor(Color.WHITE);
        row.addView(label);

        Switch toggle = new Switch(this);
        toggle.setChecked(app.whitelisted);
        if (glass) toggle.setTextColor(Color.WHITE);
        toggle.setOnCheckedChangeListener((v, checked) -> {
            app.whitelisted = checked;
            if (checked) {
                InterceptStore.addWhitelisted(this, app.pkg);
                LogStore.append(this, "白名单", app.pkg, "已加入白名单（管理页）");
                Toast.makeText(this, "已加入白名单：" + app.label, Toast.LENGTH_SHORT).show();
            } else {
                InterceptStore.removeWhitelisted(this, app.pkg);
                LogStore.append(this, "白名单", app.pkg, "已移出白名单（管理页）");
                Toast.makeText(this, "已移出白名单：" + app.label, Toast.LENGTH_SHORT).show();
            }
            sortApps(apps);
            renderList();
        });
        row.addView(toggle);
        return row;
    }
}
