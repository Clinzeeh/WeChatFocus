package local.wechatfocus;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import org.json.JSONArray;
import org.json.JSONException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import android.service.notification.NotificationListenerService;

public final class MainActivity extends Activity {
    private TextView status;
    private TextView observed;
    private SharedPreferences prefs;
    private LinearLayout cards;
    private AppUpdater updater;
    private String displayedTitle;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("focus", MODE_PRIVATE);
        WeChatListener.ensureChannel(this);
        updater = new AppUpdater(this);

        ScrollView scroll = new ScrollView(this);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setBackgroundColor(0xffedf6f3);
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad, pad, pad);
        scroll.setClipToPadding(false);
        scroll.setFitsSystemWindows(true);
        scroll.addView(layout);
        setContentView(scroll);

        TextView heading = new TextView(this);
        heading.setText("微信通知白名单");
        heading.setTextSize(26);
        heading.setTextColor(0xff124c43);
        layout.addView(heading);
        status = new TextView(this);
        layout.addView(status);
        button(layout, "开启系统通知读取权限",
                () -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        button(layout, "允许白名单提醒", () -> {
            if (Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
            } else {
                startActivity(new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())
                        .putExtra(Settings.EXTRA_CHANNEL_ID, WeChatListener.CHANNEL));
            }
        });

        observed = new TextView(this);
        observed.setTextIsSelectable(true);
        observed.setTextColor(0xff124c43);
        layout.addView(observed);
        button(layout, "读取刚收到的微信通知标题", () -> {
            WeChatListener.refreshTitle();
            refresh();
            if (!WeChatListener.connected) status.postDelayed(this::refresh, 1200);
        });
        button(layout, "复制显示的标题", () -> {
            if (!hasTitle()) return;
            getSystemService(ClipboardManager.class).setPrimaryClip(
                    ClipData.newPlainText("微信通知标题", displayedTitle));
            toast("已复制标题");
        });

        TextView listHeading = new TextView(this);
        listHeading.setText("白名单");
        listHeading.setTextSize(21);
        listHeading.setTextColor(0xff124c43);
        layout.addView(listHeading);
        cards = new LinearLayout(this);
        cards.setOrientation(LinearLayout.VERTICAL);
        layout.addView(cards);
        loadCards();
        button(layout, "添加联系人或群聊", () -> addCard("", ""));
        button(layout, "用显示的标题添加", () -> {
            if (!hasTitle()) return;
            if (cards.getChildCount() == 1 && fieldAt(cards.getChildAt(0), 0).isEmpty()
                    && fieldAt(cards.getChildAt(0), 1).isEmpty()) {
                ((EditText) ((LinearLayout) cards.getChildAt(0)).getChildAt(0))
                        .setText(displayedTitle);
            } else {
                addCard(displayedTitle, "");
            }
        });
        button(layout, "保存白名单", this::saveCards);

        Switch enabled = new Switch(this);
        enabled.setText("开启白名单提醒");
        enabled.setChecked(prefs.getBoolean("enabled", false));
        enabled.setOnCheckedChangeListener((view, checked) ->
                prefs.edit().putBoolean("enabled", checked).apply());
        layout.addView(enabled);
        TextView instructions = new TextView(this);
        instructions.setText("\n在安卓的微信通知设置里把消息提醒设为静默，保留通知权限。微信会话需要能够产生系统通知。用显示的完整标题匹配，重名会话无法区分。");
        layout.addView(instructions);
        button(layout, "检查更新", () -> updater.check(true));
        updater.check(false);
    }

    @Override protected void onResume() {
        super.onResume();
        updater.onResume();
        refresh();
    }

    private void refresh() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        boolean listening = manager.isNotificationListenerAccessGranted(
                new ComponentName(this, WeChatListener.class));
        if (listening && !WeChatListener.connected) {
            NotificationListenerService.requestRebind(new ComponentName(this, WeChatListener.class));
        }
        boolean alerts = manager.areNotificationsEnabled()
                && manager.getNotificationChannel(WeChatListener.CHANNEL).getImportance()
                        >= NotificationManager.IMPORTANCE_DEFAULT;
        status.setText("通知读取：" + (listening ? (WeChatListener.connected ? "已连接" : "已授权，等待连接") : "未授权")
                + "    提醒：" + (alerts ? "已开启" : "未开启或静默"));
        String title = WeChatListener.lastTitle;
        displayedTitle = "等待微信通知".equals(title) ? null : title;
        observed.setText("最近识别的微信通知标题：" + title);
    }

    private boolean hasTitle() {
        if (displayedTitle != null) return true;
        toast("先让微信收到一条新通知，再读取标题");
        return false;
    }

    private void loadCards() {
        String saved = prefs.getString("cards", null);
        if (saved != null) {
            try {
                JSONArray rows = new JSONArray(saved);
                for (int i = 0; i < rows.length(); i++) {
                    JSONArray row = rows.getJSONArray(i);
                    addCard(row.optString(0), row.optString(1));
                }
            } catch (JSONException ignored) {
                cards.removeAllViews();
            }
        }
        if (cards.getChildCount() == 0) {
            for (String title : prefs.getString("titles", "").split("\\R")) {
                if (!title.trim().isEmpty()) addCard(title.trim(), "");
            }
        }
        if (cards.getChildCount() == 0) addCard("", "");
    }

    private void addCard(String title, String alias) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(12 * getResources().getDisplayMetrics().density);
        card.setPadding(padding, padding, padding, padding);
        GradientDrawable background = new GradientDrawable();
        background.setColor(Color.WHITE);
        background.setCornerRadius(padding);
        card.setBackground(background);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = padding;
        cards.addView(card, params);
        addField(card, "通知标题（联系人备注或群名）", title);
        addField(card, "备用标题（可填昵称）", alias);
        button(card, "删除这条", () -> cards.removeView(card));
    }

    private void addField(LinearLayout card, String hint, String value) {
        EditText field = new EditText(this);
        field.setInputType(InputType.TYPE_CLASS_TEXT);
        field.setSingleLine(true);
        field.setHint(hint);
        field.setText(value);
        card.addView(field);
    }

    private String fieldAt(android.view.View card, int index) {
        return ((EditText) ((LinearLayout) card).getChildAt(index)).getText().toString().trim();
    }

    private void saveCards() {
        JSONArray rows = new JSONArray();
        java.util.Set<String> titles = new java.util.LinkedHashSet<>();
        for (int i = 0; i < cards.getChildCount(); i++) {
            android.view.View card = cards.getChildAt(i);
            String title = fieldAt(card, 0);
            String alias = fieldAt(card, 1);
            if (title.isEmpty() && alias.isEmpty()) continue;
            rows.put(new JSONArray().put(title).put(alias));
            if (!title.isEmpty()) titles.add(title);
            if (!alias.isEmpty()) titles.add(alias);
        }
        prefs.edit().putString("cards", rows.toString())
                .putString("titles", String.join("\n", titles)).apply();
        toast(titles.isEmpty() ? "已清空白名单" : "白名单已保存");
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private void button(LinearLayout parent, String label, Runnable action) {
        Button button = new Button(this);
        button.setText(label);
        button.setOnClickListener(view -> action.run());
        parent.addView(button);
    }
}
