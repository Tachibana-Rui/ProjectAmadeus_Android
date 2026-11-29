package org.projectamadeus.mobile;

import android.app.Notification;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.Comparator;

public final class PhoneNotifications extends NotificationListenerService {
    private static volatile PhoneNotifications listener;

    @Override public void onListenerConnected() { listener = this; }

    @Override public void onListenerDisconnected() {
        if (listener == this) listener = null;
    }

    @Override public void onDestroy() {
        onListenerDisconnected();
        super.onDestroy();
    }

    static JSONArray read(String packageName, int limit) throws JSONException {
        PhoneNotifications service = listener;
        if (service == null) throw new IllegalStateException("通知监听正在连接，请稍后重试。");
        StatusBarNotification[] notifications = service.getActiveNotifications();
        JSONArray messages = new JSONArray();
        if (notifications == null) return messages;
        Arrays.sort(notifications, Comparator.comparingLong(StatusBarNotification::getPostTime).reversed());
        for (StatusBarNotification item : notifications) {
            Notification notification = item.getNotification();
            if ((!packageName.isEmpty() && !packageName.equals(item.getPackageName()))
                || notification.visibility == Notification.VISIBILITY_SECRET
                || (notification.flags & Notification.FLAG_GROUP_SUMMARY) != 0
                || notification.extras == null) continue;
            CharSequence title = notification.extras.getCharSequence(Notification.EXTRA_TITLE);
            CharSequence text = notification.extras.getCharSequence(Notification.EXTRA_BIG_TEXT);
            if (text == null) text = notification.extras.getCharSequence(Notification.EXTRA_TEXT);
            if (title == null && text == null) continue;
            messages.put(new JSONObject().put("package", item.getPackageName()).put("time_ms", item.getPostTime())
                .put("title", PhoneTools.clip(title, 120)).put("text", PhoneTools.clip(text, 420)));
            if (messages.length() == limit) break;
        }
        return messages;
    }
}
