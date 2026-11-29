package org.projectamadeus.mobile;

import android.Manifest;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Build;
import android.os.Looper;
import android.provider.AlarmClock;
import android.provider.CallLog.Calls;
import android.provider.CalendarContract.Events;
import android.provider.CalendarContract.Instances;
import android.provider.Settings;
import android.provider.Telephony;
import android.view.accessibility.AccessibilityManager;
import android.webkit.WebMessage;
import android.webkit.WebMessagePort;
import android.webkit.WebView;

import androidx.core.app.NotificationManagerCompat;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.DateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;

final class PhoneTools {
    static final int PERMISSION_REQUEST = 4;
    private static final long DAY = 86_400_000;
    private final Activity activity;
    private final BooleanSupplier inWorkspace;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final PhoneScreen screen;
    private WebMessagePort port;
    private Request active;
    private AlertDialog dialog;
    private boolean waitingForPermission;

    private static final class Request {
        final String id, name;
        final JSONObject args;
        final long expires = android.os.SystemClock.elapsedRealtime() + 56_000;

        Request(String id, String name, JSONObject args) {
            this.id = id;
            this.name = name;
            this.args = args;
        }
    }

    PhoneTools(Activity activity, BooleanSupplier inWorkspace) {
        this.activity = activity;
        this.inWorkspace = inWorkspace;
        screen = new PhoneScreen(activity, worker);
    }

    void bind(WebView web, Uri origin) {
        closePort();
        WebMessagePort[] channel = web.createWebMessageChannel();
        port = channel[0];
        port.setWebMessageCallback(new WebMessagePort.WebMessageCallback() {
            @Override public void onMessage(WebMessagePort sender, WebMessage message) {
                if (sender == port && inWorkspace.getAsBoolean()) receive(message.getData());
            }
        });
        web.postWebMessage(new WebMessage("amadeus:phone-tools", new WebMessagePort[]{channel[1]}), origin);
        publishPermissions();
    }

    void closePort() {
        screen.stop();
        cancelActive();
        if (port != null) {
            port.close();
            port = null;
        }
    }

    void destroy() {
        closePort();
        worker.shutdownNow();
    }

    void cancelActive() {
        if (active != null) finish(active, "手机操作已取消。", true);
    }

    private void receive(String data) {
        if (data == null || data.length() > 4096) return;
        try {
            JSONObject message = new JSONObject(data);
            if (!"2.0".equals(message.optString("jsonrpc"))) return;
            JSONObject params = message.getJSONObject("params");
            String method = message.optString("method");
            if ("permissions/request".equals(method)) {
                requestPhonePermission(params.optString("permission"));
                return;
            }
            if ("notifications/cancelled".equals(method)) {
                if (active != null && active.id.equals(params.optString("requestId"))) cancelActive();
                screen.cancel(params.optString("requestId"));
                return;
            }
            if ("notifications/screen_stop".equals(method)) {
                screen.stop();
                return;
            }
            String id = message.optString("id");
            if (!"tools/call".equals(method) || !id.matches("[A-Za-z0-9_-]{22}")) return;
            String tool = params.getString("name");
            JSONObject args = params.getJSONObject("arguments");
            if ("phone_screen_open".equals(tool) || "phone_screen_step".equals(tool)) {
                if (active != null || waitingForPermission) {
                    reply(id, "请先完成当前手机操作。", true);
                    return;
                }
                screen.request(id, params.optString("screen_turn"), tool, args,
                    (result, error, image) -> reply(id, result, error, image));
                return;
            }
            if (active != null || screen.running() || waitingForPermission || !activity.hasWindowFocus()) {
                reply(id, "手机当前无法确认新的操作。", true);
                return;
            }
            Request request = new Request(id, tool, args);
            confirm(request, description(request));
        } catch (JSONException | IllegalArgumentException ignored) {}
    }

    private boolean granted(String permission) {
        return activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean accessibilityEnabled() {
        AccessibilityManager manager = activity.getSystemService(AccessibilityManager.class);
        if (manager == null) return false;
        ComponentName appService = new ComponentName(activity, PhoneAccessibilityService.class);
        for (AccessibilityServiceInfo service : manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)) {
            var info = service.getResolveInfo().serviceInfo;
            if (appService.equals(new ComponentName(info.packageName, info.name))) return true;
        }
        return false;
    }

    void publishPermissions() {
        if (port == null) return;
        try {
            JSONObject state = new JSONObject()
                .put("alarm", granted("com.android.alarm.permission.SET_ALARM"))
                .put("calendarRead", granted(Manifest.permission.READ_CALENDAR))
                .put("calendarWrite", granted(Manifest.permission.WRITE_CALENDAR))
                .put("sms", granted(Manifest.permission.READ_SMS))
                .put("callLog", granted(Manifest.permission.READ_CALL_LOG))
                .put("accessibility", accessibilityEnabled())
                .put("screen", Build.VERSION.SDK_INT >= 34);
            port.postMessage(new WebMessage(new JSONObject().put("jsonrpc", "2.0")
                .put("method", "notifications/permissions").put("params", state).toString()));
        } catch (JSONException | IllegalStateException ignored) {}
    }

    private void requestPhonePermission(String permission) {
        if (active != null || waitingForPermission || !activity.hasWindowFocus()) return;
        if ("accessibility".equals(permission)) {
            new AlertDialog.Builder(activity).setTitle("开启 Amadeus 无障碍服务")
                .setMessage("前往 Android 无障碍设置，手动启用 Amadeus。")
                .setNegativeButton("取消", null)
                .setPositiveButton("前往设置", (dialog, which) -> {
                    try { activity.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
                    catch (ActivityNotFoundException ignored) {}
                }).show();
            return;
        }
        String[] permissions = switch (permission) {
            case "calendar" -> new String[]{Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR};
            case "sms" -> new String[]{Manifest.permission.READ_SMS};
            case "call-log" -> new String[]{Manifest.permission.READ_CALL_LOG};
            default -> new String[0];
        };
        if (permissions.length > 0 && !requestMissingPermissions(permissions)) publishPermissions();
    }

    private String description(Request request) throws JSONException {
        JSONObject args = request.args;
        switch (request.name) {
            case "phone_set_alarm":
                int hour = bounded(args, "hour", 0, 23), minute = bounded(args, "minute", 0, 59);
                return "在系统时钟中新增闹钟 " + String.format(Locale.ROOT, "%02d:%02d", hour, minute)
                    + " " + clip(args.optString("label"), 80) + "。";
            case "phone_list_calendar":
                return "读取未来 " + bounded(args, "days", 1, 30) + " 天的日程并发送给 Amadeus 服务与模型。";
            case "phone_update_calendar":
                long event = args.getLong("event_id");
                String title = args.optString("title", "");
                boolean changeTime = args.has("start_ms");
                long start = changeTime ? args.getLong("start_ms") : 0, end = args.optLong("end_ms", 0);
                if (event <= 0 || title.length() > 200 || (changeTime && (start < 0 || end <= start))
                    || (title.isEmpty() && !changeTime)) throw new IllegalArgumentException();
                DateFormat format = DateFormat.getDateTimeInstance();
                return "修改日程 #" + event + (title.isEmpty() ? "" : "\n标题改为 " + title)
                    + (changeTime ? "\n时间改为 " + format.format(new Date(start)) + " 至 " + format.format(new Date(end)) : "");
            case "phone_read_sms":
                String sender = args.optString("sender");
                return "读取最近 " + bounded(args, "limit", 1, 8) + " 条"
                    + (sender.isEmpty() ? "" : "来自 " + clip(sender, 80) + " 的")
                    + "短信并发送给 Amadeus 服务与模型。";
            case "phone_read_call_log":
                String direction = switch (args.optString("type", "all")) {
                    case "incoming" -> "来电";
                    case "outgoing" -> "去电";
                    case "missed" -> "未接来电";
                    case "all" -> "通话";
                    default -> throw new IllegalArgumentException("Unsupported call log type");
                };
                return "读取最近 " + bounded(args, "limit", 1, 8) + " 条" + direction
                    + "记录（号码、时间、类型、时长），并发送给 Amadeus 服务与模型。";
            case "phone_list_notifications":
                String app = args.optString("package");
                return "读取最近 " + bounded(args, "limit", 1, 8) + " 条"
                    + (app.isEmpty() ? "" : "来自 " + clip(app, 160) + " 的")
                    + "当前应用通知并发送给 Amadeus 服务与模型。";
            default:
                throw new IllegalArgumentException("Unsupported phone tool");
        }
    }

    private void confirm(Request request, String description) {
        active = request;
        dialog = new AlertDialog.Builder(activity).setTitle("Amadeus 手机工具").setMessage(description)
            .setPositiveButton("确认", (d, which) -> prepare(request))
            .setNegativeButton("拒绝", (d, which) -> finish(request, "用户拒绝了本次操作。", true))
            .setOnCancelListener(d -> finish(request, "用户取消了本次操作。", true)).show();
        handler.postDelayed(() -> {
            if (active == request) finish(request, "手机确认超时。", true);
        }, 56_000);
    }

    private void prepare(Request request) {
        if (!canRun(request)) return;
        String[] required;
        switch (request.name) {
            case "phone_list_calendar": required = new String[]{Manifest.permission.READ_CALENDAR}; break;
            case "phone_update_calendar":
                required = new String[]{Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR}; break;
            case "phone_read_sms": required = new String[]{Manifest.permission.READ_SMS}; break;
            case "phone_read_call_log": required = new String[]{Manifest.permission.READ_CALL_LOG}; break;
            default: required = new String[0];
        }
        if (!requestMissingPermissions(required)) execute(request);
    }

    private boolean requestMissingPermissions(String... required) {
        String[] missing = Arrays.stream(required).filter(permission -> !granted(permission)).toArray(String[]::new);
        if (missing.length == 0) return false;
        waitingForPermission = true;
        activity.requestPermissions(missing, PERMISSION_REQUEST);
        return true;
    }

    void onPermissionsResult(int[] grants) {
        waitingForPermission = false;
        publishPermissions();
        Request request = active;
        if (request == null) return;
        if (grants.length > 0 && Arrays.stream(grants).allMatch(grant -> grant == PackageManager.PERMISSION_GRANTED)) {
            execute(request);
        } else {
            finish(request, "Android 未授予所需权限。", true);
        }
    }

    private boolean canRun(Request request) {
        return active == request && inWorkspace.getAsBoolean() && android.os.SystemClock.elapsedRealtime() < request.expires;
    }

    private void execute(Request request) {
        if (!canRun(request)) return;
        try {
            if ("phone_set_alarm".equals(request.name)) {
                activity.startActivity(new Intent(AlarmClock.ACTION_SET_ALARM)
                    .putExtra(AlarmClock.EXTRA_HOUR, request.args.getInt("hour"))
                    .putExtra(AlarmClock.EXTRA_MINUTES, request.args.getInt("minute"))
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    .putExtra(AlarmClock.EXTRA_MESSAGE, clip(request.args.optString("label"), 80)));
                finish(request, "已向系统时钟提交新增闹钟，以时钟记录为准。", false);
                return;
            }
            if ("phone_list_notifications".equals(request.name) &&
                !NotificationManagerCompat.getEnabledListenerPackages(activity).contains(activity.getPackageName())) {
                activity.startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
                finish(request, "已打开通知使用权设置，启用 Amadeus 后可重新请求。", true);
                return;
            }
        } catch (ActivityNotFoundException | SecurityException | JSONException error) {
            finish(request, "手机没有可用的系统应用或相关权限。", true);
            return;
        }
        worker.execute(() -> {
            String result;
            boolean failed = false;
            try {
                switch (request.name) {
                    case "phone_list_calendar": result = listCalendar(request.args.getInt("days")); break;
                    case "phone_update_calendar": result = changeCalendar(request.args); break;
                    case "phone_read_sms": result = readSms(request.args); break;
                    case "phone_read_call_log": result = readCallLog(request.args); break;
                    case "phone_list_notifications":
                        result = new JSONObject().put("notifications", PhoneNotifications.read(
                            request.args.optString("package"), request.args.getInt("limit"))).toString();
                        break;
                    default: throw new IllegalArgumentException();
                }
            } catch (IllegalStateException error) {
                result = error.getMessage(); failed = true;
            } catch (RuntimeException | JSONException error) {
                result = "系统无法完成此操作，请检查 Android 权限和对应的系统应用。"; failed = true;
            }
            String text = result;
            boolean isError = failed;
            activity.runOnUiThread(() -> { if (canRun(request)) finish(request, text, isError); });
        });
    }

    private String listCalendar(int days) throws JSONException {
        long now = System.currentTimeMillis();
        Uri.Builder range = Instances.CONTENT_URI.buildUpon();
        ContentUris.appendId(range, now);
        ContentUris.appendId(range, now + days * DAY);
        JSONArray events = new JSONArray();
        try (Cursor rows = activity.getContentResolver().query(range.build(), new String[]{
            Instances.EVENT_ID, Instances.TITLE, Instances.BEGIN, Instances.END, Instances.ALL_DAY, Instances.RRULE
        }, null, null, Instances.BEGIN + " ASC")) {
            if (rows == null) throw new IllegalStateException("日历数据不可用。");
            while (events.length() < 20 && rows.moveToNext()) {
                events.put(new JSONObject().put("event_id", rows.getLong(0)).put("title", clip(rows.getString(1), 120))
                    .put("start_ms", rows.getLong(2)).put("end_ms", rows.getLong(3))
                    .put("all_day", rows.getInt(4) != 0).put("repeating", !rows.isNull(5)));
            }
        }
        return new JSONObject().put("timezone", TimeZone.getDefault().getID()).put("events", events).toString();
    }

    private String changeCalendar(JSONObject args) throws JSONException {
        Uri event = ContentUris.withAppendedId(Events.CONTENT_URI, args.getLong("event_id"));
        ContentValues values = new ContentValues();
        if (args.has("title")) values.put(Events.TITLE, args.getString("title"));
        if (args.has("start_ms")) {
            values.put(Events.DTSTART, args.getLong("start_ms"));
            values.put(Events.DTEND, args.getLong("end_ms"));
        }
        String selection = Events.RRULE + " IS NULL AND " + Events.RDATE + " IS NULL AND " + Events.ORIGINAL_ID + " IS NULL";
        if (args.has("start_ms")) selection += " AND " + Events.ALL_DAY + "=0";
        if (activity.getContentResolver().update(event, values, selection, null) != 1) {
            throw new IllegalStateException("找不到可修改的单次日程；全天日程改时间、重复日程或只读日历请在系统日历中操作。");
        }
        return "已更新系统日历中的日程 #" + args.getLong("event_id") + "。";
    }

    private String readSms(JSONObject args) throws JSONException {
        String sender = args.optString("sender");
        int limit = args.getInt("limit");
        JSONArray messages = new JSONArray();
        try (Cursor rows = activity.getContentResolver().query(Telephony.Sms.Inbox.CONTENT_URI,
            new String[]{Telephony.Sms.ADDRESS, Telephony.Sms.DATE, Telephony.Sms.BODY},
            sender.isEmpty() ? null : Telephony.Sms.ADDRESS + "=?",
            sender.isEmpty() ? null : new String[]{sender}, Telephony.Sms.DEFAULT_SORT_ORDER)) {
            if (rows == null) throw new IllegalStateException("短信收件箱不可用。");
            while (messages.length() < limit && rows.moveToNext()) {
                messages.put(new JSONObject().put("sender", clip(rows.getString(0), 80))
                    .put("time_ms", rows.getLong(1)).put("text", clip(rows.getString(2), 480)));
            }
        }
        return new JSONObject().put("messages", messages).toString();
    }

    private String readCallLog(JSONObject args) throws JSONException {
        int limit = bounded(args, "limit", 1, 8);
        int type = switch (args.optString("type", "all")) {
            case "incoming" -> Calls.INCOMING_TYPE;
            case "outgoing" -> Calls.OUTGOING_TYPE;
            case "missed" -> Calls.MISSED_TYPE;
            case "all" -> 0;
            default -> throw new IllegalArgumentException("Unsupported call log type");
        };
        Uri uri = Calls.CONTENT_URI.buildUpon().appendQueryParameter(Calls.LIMIT_PARAM_KEY, Integer.toString(limit)).build();
        JSONArray calls = new JSONArray();
        try (Cursor rows = activity.getContentResolver().query(uri,
            new String[]{Calls.NUMBER, Calls.DATE, Calls.TYPE, Calls.DURATION},
            type == 0 ? null : Calls.TYPE + "=?", type == 0 ? null : new String[]{Integer.toString(type)}, Calls.DEFAULT_SORT_ORDER)) {
            if (rows == null) throw new IllegalStateException("系统通话记录不可用。");
            while (calls.length() < limit && rows.moveToNext()) {
                String kind = switch (rows.getInt(2)) {
                    case Calls.INCOMING_TYPE -> "incoming";
                    case Calls.OUTGOING_TYPE -> "outgoing";
                    case Calls.MISSED_TYPE -> "missed";
                    case Calls.REJECTED_TYPE -> "rejected";
                    case Calls.BLOCKED_TYPE -> "blocked";
                    case Calls.VOICEMAIL_TYPE -> "voicemail";
                    case Calls.ANSWERED_EXTERNALLY_TYPE -> "answered_elsewhere";
                    default -> "other";
                };
                calls.put(new JSONObject().put("number", clip(rows.getString(0), 80))
                    .put("time_ms", rows.getLong(1)).put("type", kind).put("duration_seconds", rows.getLong(3)));
            }
        }
        return new JSONObject().put("calls", calls).toString();
    }

    private void finish(Request request, String text, boolean error) {
        if (active != request) return;
        active = null;
        if (dialog != null) {
            dialog.dismiss();
            dialog = null;
        }
        reply(request.id, text, error);
    }

    private void reply(String id, String text, boolean error) {
        reply(id, text, error, null);
    }

    private void reply(String id, String text, boolean error, String image) {
        if (port == null) return;
        try {
            JSONObject block = new JSONObject().put("type", "text").put("text", clip(text, 9500));
            JSONArray content = new JSONArray().put(block);
            if (!error && image != null) {
                content.put(new JSONObject().put("type", "image").put("mimeType", "image/jpeg").put("data", image));
            }
            JSONObject result = new JSONObject().put("isError", error).put("content", content);
            port.postMessage(new WebMessage(new JSONObject().put("jsonrpc", "2.0").put("id", id)
                .put("result", result).toString()));
        } catch (JSONException | IllegalStateException ignored) {}
    }

    private static int bounded(JSONObject data, String field, int min, int max) throws JSONException {
        int value = data.getInt(field);
        if (value < min || value > max) throw new IllegalArgumentException(field);
        return value;
    }

    static String clip(CharSequence value, int max) {
        if (value == null) return "";
        int end = Math.min(value.length(), max);
        if (end < value.length() && Character.isHighSurrogate(value.charAt(end - 1))) end--;
        return value.subSequence(0, end).toString();
    }
}
