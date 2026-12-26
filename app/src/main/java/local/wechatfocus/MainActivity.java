package local.wechatfocus;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationManager;
import android.content.ComponentName;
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

public final class MainActivity extends Activity {
    private TextView status;
    private TextView observed;
    private SharedPreferences prefs;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("focus", MODE_PRIVATE);
        WeChatListener.ensureChannel(this);

        ScrollView scroll = new ScrollView(this);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad, pad, pad);
        scroll.setClipToPadding(false);
        scroll.setFitsSystemWindows(true);
        scroll.addView(layout);
        setContentView(scroll);

        TextView heading = new TextView(this);
        heading.setText("微信通知白名单");
        heading.setTextSize(26);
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

        EditText titles = new EditText(this);
        titles.setHint("联系人或群聊标题，每行一个");
        titles.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        titles.setMinLines(3);
        titles.setText(prefs.getString("titles", ""));
        layout.addView(titles);
        button(layout, "保存白名单", () -> prefs.edit()
                .putString("titles", titles.getText().toString()).apply());
        observed = new TextView(this);
        layout.addView(observed);
        button(layout, "读取刚收到的微信通知标题", this::refresh);

        Switch enabled = new Switch(this);
        enabled.setText("开启白名单提醒");
        enabled.setChecked(prefs.getBoolean("enabled", false));
        enabled.setOnCheckedChangeListener((view, checked) ->
                prefs.edit().putBoolean("enabled", checked).apply());
        layout.addView(enabled);
        TextView instructions = new TextView(this);
        instructions.setText("\n在安卓的微信通知设置里把消息提醒设为静默，保留通知权限。微信会话需要能够产生系统通知。用显示的完整标题匹配，重名会话无法区分。");
        layout.addView(instructions);
    }

    @Override protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        boolean listening = manager.isNotificationListenerAccessGranted(
                new ComponentName(this, WeChatListener.class));
        boolean alerts = manager.areNotificationsEnabled()
                && manager.getNotificationChannel(WeChatListener.CHANNEL).getImportance()
                        >= NotificationManager.IMPORTANCE_DEFAULT;
        status.setText("通知读取：" + (listening ? "已授权" : "未授权")
                + "    提醒：" + (alerts ? "已开启" : "未开启或静默"));
        observed.setText("最近识别的微信通知标题：" + WeChatListener.lastTitle);
    }

    private void button(LinearLayout parent, String label, Runnable action) {
        Button button = new Button(this);
        button.setText(label);
        button.setOnClickListener(view -> action.run());
        parent.addView(button);
    }
}
