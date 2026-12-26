package local.wechatfocus;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import java.util.LinkedHashMap;
import java.util.Map;

public final class WeChatListener extends NotificationListenerService {
    static final String CHANNEL = "selected_chat";
    static volatile String lastTitle = "等待微信通知";
    static volatile boolean connected;
    private final Map<String, Long> seen = new LinkedHashMap<>();

    static void ensureChannel(Context context) {
        NotificationChannel channel = new NotificationChannel(CHANNEL,
                "白名单会话提醒", NotificationManager.IMPORTANCE_HIGH);
        context.getSystemService(NotificationManager.class).createNotificationChannel(channel);
    }

    @Override public void onListenerConnected() {
        live = this;
        connected = true;
        refreshTitle();
    }

    @Override public void onListenerDisconnected() {
        live = null;
        connected = false;
        requestRebind(new android.content.ComponentName(this, WeChatListener.class));
    }

    private static volatile WeChatListener live;

    static void refreshTitle() {
        WeChatListener listener = live;
        if (listener == null) return;
        StatusBarNotification[] active = listener.getActiveNotifications();
        if (active == null) return;
        long newest = Long.MIN_VALUE;
        for (StatusBarNotification item : active) {
            String name = titleOf(item);
            if (name != null && item.getPostTime() > newest) {
                newest = item.getPostTime();
                lastTitle = name;
            }
        }
    }

    private static String titleOf(StatusBarNotification posted) {
        if (!"com.tencent.mm".equals(posted.getPackageName())) return null;
        Notification original = posted.getNotification();
        if ((original.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return null;
        Bundle extras = original.extras;
        if (extras == null) return null;
        CharSequence title = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE);
        if (title == null || title.toString().trim().isEmpty()) {
            title = extras.getCharSequence(Notification.EXTRA_TITLE);
        }
        return title == null || title.toString().trim().isEmpty() ? null : title.toString().trim();
    }

    @Override public void onNotificationPosted(StatusBarNotification posted) {
        String name = titleOf(posted);
        if (name == null) return;
        lastTitle = name;
        Notification original = posted.getNotification();

        SharedPreferences prefs = getSharedPreferences("focus", MODE_PRIVATE);
        if (!prefs.getBoolean("enabled", false)) return;
        if (!matches(prefs.getString("titles", ""), name)) return;

        Long previous = seen.put(posted.getKey(), posted.getPostTime());
        if (seen.size() > 64) seen.remove(seen.keySet().iterator().next());
        if (previous != null && previous == posted.getPostTime()) return;

        ensureChannel(this);
        Notification.Builder reminder = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(name)
                .setContentText("收到微信消息")
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setAutoCancel(true);
        if (original.contentIntent != null) reminder.setContentIntent(original.contentIntent);
        getSystemService(NotificationManager.class).notify(posted.getKey(), 1, reminder.build());
    }

    private static boolean matches(String allowlist, String title) {
        for (String entry : allowlist.split("\\R")) {
            if (title.equals(entry.trim())) return true;
        }
        return false;
    }
}
