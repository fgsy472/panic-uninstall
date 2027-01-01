package com.fgsy472.panicuninstall;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.Switch;
import android.widget.TextView;

/**
 * 液态玻璃 UI（原生 Views 实现，1.3.0）。
 *
 * GitHub 调研结论（详见 README）：主流液态玻璃库 Kyant0/AndroidLiquidGlass
 * （Apache-2.0）与 shayann07/liquidglass（Apache-2.0）都是 Kotlin/Jetpack
 * Compose 技术栈，styropyr0/Prismal（MIT）虽支持经典 Views，但依赖 Kotlin
 * 2.0 + JitPack + OpenGL ES 渲染管线，与本项目 Java Views + 手动编译流程
 * 无法合理并入。因此参考这些库的设计语言（半透明磨砂、边缘高光、折射感
 * 渐变、大圆角），用原生 Views 实现等效视觉：
 * 彩色渐变背景 + 半透明磨砂卡片 + 渐变高光描边 + 大圆角；
 * 确认弹窗在 API 31+ 使用窗口背景模糊（setBackgroundBlurRadius），
 * 低版本降级为半透明磨砂。关闭开关即恢复原有简洁风格。
 */
public final class Glass {
    private Glass() {}

    /** 彩色渐变背景：深蓝 → 紫 → 青，衬托半透明玻璃卡片。 */
    public static GradientDrawable background() {
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF1A237E, 0xFF4A148C, 0xFF006064, 0xFF880E4F});
        g.setGradientType(GradientDrawable.LINEAR_GRADIENT);
        return g;
    }

    /** 磨砂玻璃卡片：半透明白渐变 + 高光描边 + 大圆角。 */
    public static GradientDrawable card(float density) {
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x59FFFFFF, 0x26FFFFFF, 0x14FFFFFF});
        g.setCornerRadius(24 * density);
        g.setStroke(Math.max(1, (int) density), 0x8CFFFFFF);
        return g;
    }

    /** 玻璃按钮：更实的半透明 + 高光描边 + 胶囊圆角。 */
    public static GradientDrawable button(float density) {
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x73FFFFFF, 0x33FFFFFF});
        g.setCornerRadius(28 * density);
        g.setStroke(Math.max(1, (int) density), 0xA6FFFFFF);
        return g;
    }

    /**
     * 给主界面整棵视图树套液态玻璃风格。调用前布局已 setContentView。
     * 只改背景/文字颜色，不动任何逻辑与布局结构，关闭时不调用即可。
     */
    public static void applyMain(Activity activity) {
        View root = activity.findViewById(android.R.id.content);
        if (root instanceof ViewGroup && ((ViewGroup) root).getChildCount() > 0) {
            View scroll = ((ViewGroup) root).getChildAt(0);
            scroll.setBackground(background());
            float density = activity.getResources().getDisplayMetrics().density;
            styleTree(scroll, density);
        }
        if (Build.VERSION.SDK_INT >= 31) {
            activity.getWindow().setStatusBarColor(Color.TRANSPARENT);
        }
    }

    private static void styleTree(View view, float density) {
        if (view instanceof Button) {
            Button b = (Button) view;
            b.setBackground(button(density));
            b.setTextColor(Color.WHITE);
            b.setAllCaps(false);
            b.setElevation(0);
            b.setStateListAnimator(null);
        } else if (view instanceof Switch) {
            ((Switch) view).setTextColor(Color.WHITE);
        } else if (view instanceof TextView) {
            TextView t = (TextView) view;
            t.setTextColor(Color.WHITE);
            if (t.getBackground() != null) {
                // 原本带色块背景的状态卡片 → 磨砂玻璃卡片
                t.setBackground(card(density));
                int pad = (int) (14 * density);
                t.setPadding(pad, pad, pad, pad);
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                styleTree(group.getChildAt(i), density);
            }
        }
    }

    /** 动态生成的视图（如已冻结列表）单独套玻璃风格。 */
    public static void styleDynamic(View view, float density) {
        styleTree(view, density);
    }

    /** 确认弹窗玻璃化：渐变背景 + 玻璃卡片容器 + API 31+ 窗口背景模糊。 */
    public static void applyConfirm(Activity activity, ViewGroup cardContainer) {
        float density = activity.getResources().getDisplayMetrics().density;
        cardContainer.setBackground(card(density));
        styleTree(cardContainer, density);
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                activity.getWindow().setBackgroundBlurRadius((int) (40 * density));
            } catch (Exception ignored) {}
        }
    }
}
