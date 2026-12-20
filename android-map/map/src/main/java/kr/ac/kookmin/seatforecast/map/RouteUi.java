package kr.ac.kookmin.seatforecast.map;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.Chip;

/**
 * 지도와 경로 목록에서 함께 쓰는 카드 · 알약 · 버튼 · 칩 — 팀 앱 A 홈 · B 대안과 같은 색과 모양.
 * (빨강 #C8102E, 바탕 #F2F3F5, 흰 카드 모서리 16dp, 확률 알약 초록 · 노랑 · 빨강)
 */
final class RouteUi {
    static final int INK = 0xff1f2024;
    static final int BODY = 0xff2b2f36;
    static final int MUTED = 0xff626872;
    static final int RED = 0xffc8102e;
    static final int RED_LIGHT = 0xfffdedee;
    static final int BORDER = 0xffe5e7eb;
    static final int SURFACE = 0xffffffff;
    static final int BACKGROUND = 0xfff2f3f5;
    static final int GRAY_LINE = 0xff9aa1ad;
    /** 경로 목록 화면의 경로 순서 색 (1 = 팀 빨강) */
    static final int[] COLORS = {RED, 0xff7c3aed, 0xff2563eb, 0xff667080};

    enum Level { HIGH, MID, LOW, UNKNOWN }

    private final Activity activity;

    RouteUi(Activity activity) { this.activity = activity; }

    int dp(int value) { return Math.round(value * activity.getResources().getDisplayMetrics().density); }

    LinearLayout column() {
        LinearLayout view = new LinearLayout(activity);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    LinearLayout row() {
        LinearLayout view = new LinearLayout(activity);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    TextView text(String value, int size, int color, boolean bold) {
        TextView view = new TextView(activity);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    /** 빨간 채운 버튼 (A 홈 HomeButton 과 같음) — 다시 시도 등 */
    MaterialButton primaryButton(String label, Runnable action) {
        MaterialButton button = new MaterialButton(activity);
        button.setText(label);
        button.setCornerRadius(dp(10));
        button.setMinHeight(dp(48));
        button.setInsetTop(0);
        button.setInsetBottom(0);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setBackgroundTintList(ColorStateList.valueOf(RED));
        button.setTextColor(SURFACE);
        button.setOnClickListener(v -> action.run());
        return button;
    }

    MaterialButton secondaryButton(String label, View.OnClickListener action) {
        MaterialButton button = new MaterialButton(activity, null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        button.setText(label);
        button.setTextSize(14);
        button.setAllCaps(false);
        button.setLetterSpacing(0);
        button.setMinHeight(dp(48));
        button.setMinimumWidth(0);
        button.setMinWidth(0);
        button.setPadding(dp(12), 0, dp(12), 0);
        button.setStrokeWidth(0);
        button.setCornerRadius(dp(12));
        button.setInsetTop(dp(3));
        button.setInsetBottom(dp(3));
        button.setBackgroundTintList(ColorStateList.valueOf(BACKGROUND));
        button.setTextColor(BODY);
        button.setOnClickListener(action);
        return button;
    }

    Chip choiceChip(String label) {
        Chip chip = new Chip(activity);
        chip.setText(label);
        chip.setCheckable(true);
        chip.setCheckedIconVisible(false);
        chip.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        int[][] states = {{android.R.attr.state_checked}, {}};
        chip.setChipBackgroundColor(new ColorStateList(states, new int[]{RED_LIGHT, BACKGROUND}));
        chip.setChipStrokeWidth(0);
        chip.setTextColor(new ColorStateList(states, new int[]{RED, BODY}));
        chip.setEnsureMinTouchTargetSize(true);
        return chip;
    }

    /** 상태 · 확률 알약 */
    TextView pill(String label, Level level) {
        TextView view = text(label, 12, color(level), true);
        view.setPadding(dp(10), dp(3), dp(10), dp(3));
        view.setBackground(background(bg(level), 0, 999));
        return view;
    }

    void stylePill(TextView view, String label, Level level) {
        view.setText(label);
        view.setTextColor(color(level));
        view.setBackground(background(bg(level), 0, 999));
        view.setVisibility(View.VISIBLE);
    }

    /** 경로 카드 바탕 — 흰 바탕 모서리 16dp, 선택이면 빨간 테두리 1.5dp (B 추천 카드와 같음) */
    void card(View view, boolean selected) {
        view.setBackgroundResource(selected ? R.drawable.map_bg_card_selected : R.drawable.map_bg_card);
    }

    GradientDrawable background(int fill, int stroke, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(radius));
        if (stroke != 0) drawable.setStroke(dp(1), stroke);
        return drawable;
    }

    static int color(Level level) {
        switch (level) {
            case HIGH: return 0xff1e9e5a;
            case MID: return 0xffb45309;
            case LOW: return RED;
            default: return 0xff6b7280;
        }
    }

    static int bg(Level level) {
        switch (level) {
            case HIGH: return 0xffe6f4ec;
            case MID: return 0xfffef3c7;
            case LOW: return 0xfffbe9ec;
            default: return 0xffeeeff1;
        }
    }

    static void insets(Activity activity, View root) {
        if (Build.VERSION.SDK_INT >= 30) {
            activity.getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets bars = insets.getInsets(
                        android.view.WindowInsets.Type.systemBars()
                                | android.view.WindowInsets.Type.displayCutout());
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return insets;
            });
        }
    }

    /** "8800번" · 지하철은 그대로 ("수인분당선") — 숫자로 시작하지 않는 노선(호선 · 선)에는 "번"을 붙이지 않음 */
    static String routeName(String route) {
        if (route == null || route.isEmpty()) return "";
        if (route.endsWith("선") || route.endsWith("호선") || !Character.isDigit(route.charAt(0))
                && !route.matches("^[A-Za-z]{1,2}\\d.*")) return route;
        return route + "번";
    }

    static String routeName(org.json.JSONObject option) {
        if ("subway".equals(option.optString("first_mode"))) return option.optString("route");
        return routeName(option.optString("route"));
    }

    /** 탑승 확률 — seat_limited=false 면 "입석 가능", seat_known=false 면 "좌석 정보 없음" */
    static String probability(org.json.JSONObject option) {
        if (option.has("seat_limited") && !option.optBoolean("seat_limited", true)) return "입석 가능";
        if (option.has("seat_known") && !option.optBoolean("seat_known", true)) return "좌석 정보 없음";
        double chance = option.optDouble("board_prob", Double.NaN);
        return Double.isNaN(chance) ? "확률 미확인" : "탑승 " + Math.round(chance * 100) + "%";
    }

    /** 확률 알약 색 — 70% 이상 초록 · 40~70% 노랑 · 40% 미만 빨강 (docs/api.md), 입석 가능 = 초록, 모름 = 회색 */
    static Level probabilityLevel(org.json.JSONObject option) {
        if (option.has("seat_limited") && !option.optBoolean("seat_limited", true)) return Level.HIGH;
        if (option.has("seat_known") && !option.optBoolean("seat_known", true)) return Level.UNKNOWN;
        double chance = option.optDouble("board_prob", Double.NaN);
        if (Double.isNaN(chance)) return Level.UNKNOWN;
        return chance >= 0.7 ? Level.HIGH : chance >= 0.4 ? Level.MID : Level.LOW;
    }
}
