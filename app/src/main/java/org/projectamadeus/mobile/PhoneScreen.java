package org.projectamadeus.mobile;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.hardware.HardwareBuffer;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Base64;
import android.view.Gravity;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.Button;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.util.Comparator;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.Executor;

/** The Activity approves one task, then the accessibility service works on the selected window. */
final class PhoneScreen {
    interface Reply { void send(String text, boolean error, String image); }

    private record Target(ComponentName component, String label) {}
    private record Frame(String id, int windowId, Rect bounds, long observedAt) {}
    private record Shot(String data, int width, int height) {}

    private final Activity activity;
    private final Executor worker;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private PhoneAccessibilityService service;
    private AlertDialog picker;
    private Button stopButton;
    private Target target;
    private String turn;
    private String requestId;
    private Reply pending;
    private Frame frame;
    private long deadline;

    PhoneScreen(Activity activity, Executor worker) {
        this.activity = activity;
        this.worker = worker;
    }

    boolean running() { return pending != null || target != null; }

    void request(String id, String nextTurn, String tool, JSONObject args, Reply reply) {
        if (Build.VERSION.SDK_INT < 34 || !nextTurn.matches("[A-Za-z0-9_-]{22}")) {
            reply.send("屏幕操作需要 Android 14 或更新版本。", true, null);
            return;
        }
        if ("phone_screen_open".equals(tool)) {
            if (running() || nextTurn.equals(turn) || !activity.hasWindowFocus()) {
                reply.send("请回到 Amadeus 从对话框发起新的操作。", true, null);
                return;
            }
            PhoneAccessibilityService connected = PhoneAccessibilityService.connected();
            if (connected == null) {
                reply.send("请在 Amadeus 设置的 Android 权限中开启无障碍服务，再发起操作。", true, null);
                return;
            }
            service = connected;
            turn = nextTurn;
            begin(id, reply);
            chooseApp(PhoneTools.clip(args.optString("app_hint"), 80));
            return;
        }
        if (target == null || !nextTurn.equals(turn) || pending != null) {
            reply.send("本轮手机屏幕操作已结束或正在执行。", true, null);
            return;
        }
        begin(id, reply);
        step(args);
    }

    private void begin(String id, Reply reply) {
        requestId = id;
        pending = reply;
    }

    void cancel(String id) {
        if (id.equals(requestId)) stop();
    }

    void stop() { finish("手机屏幕操作已停止。"); }

    private void finish(String message) {
        if (picker != null) {
            picker.dismiss();
            picker = null;
        }
        if (stopButton != null) {
            stopButton.getContext().getSystemService(WindowManager.class).removeViewImmediate(stopButton);
            stopButton = null;
        }
        if (service != null) {
            service.observe(null);
            service = null;
        }
        target = null;
        frame = null;
        handler.removeCallbacksAndMessages(null);
        respond(message, true, null);
    }

    private void respond(String message, boolean error, String image) {
        Reply reply = pending;
        pending = null;
        requestId = null;
        if (reply != null) reply.send(message, error, image);
    }

    private void chooseApp(String hint) {
        var packages = activity.getPackageManager();
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        var apps = new TreeMap<String, Target>();
        for (var info : packages.queryIntentActivities(launcher, 0)) {
            String name = info.activityInfo.packageName;
            if (name.equals(activity.getPackageName()) || name.equals("com.android.settings") ||
                name.equals("com.android.systemui") || name.endsWith(".packageinstaller") ||
                name.endsWith(".permissioncontroller")) continue;
            apps.putIfAbsent(name, new Target(new ComponentName(name, info.activityInfo.name),
                info.loadLabel(packages).toString()));
        }
        Target[] choices = apps.values().stream()
            .sorted(Comparator.comparing(Target::label, String.CASE_INSENSITIVE_ORDER)).toArray(Target[]::new);
        if (choices.length == 0) {
            finish("找不到可以打开的 App。");
            return;
        }
        String[] labels = new String[choices.length];
        for (int i = 0; i < choices.length; i++) labels[i] = choices[i].label();
        String title = "选择本轮要操作的 App\n窗口截图将发送给已连接的服务及其模型。";
        if (!hint.isBlank()) title += "\n建议选择 " + hint;
        picker = new AlertDialog.Builder(activity).setTitle(title)
            .setSingleChoiceItems(labels, -1, (dialog, item) ->
                picker.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true))
            .setNegativeButton("取消", (dialog, which) -> stop())
            .setPositiveButton("开始", (dialog, which) -> {
                int index = picker.getListView().getCheckedItemPosition();
                picker = null;
                if (index >= 0) launch(launcher.setComponent(choices[index].component()), choices[index]);
                else stop();
            })
            .setOnCancelListener(dialog -> stop()).show();
        picker.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
        handler.postDelayed(() -> { if (picker != null) finish("选择 App 超时。"); }, 54_000);
    }

    private void launch(Intent intent, Target selected) {
        if (service != PhoneAccessibilityService.connected()) {
            finish("Amadeus 无障碍服务已关闭。");
            return;
        }
        target = selected;
        deadline = SystemClock.elapsedRealtime() + 90_000;
        service.observe(this);
        try {
            activity.startActivity(intent);
        } catch (RuntimeException e) {
            finish("无法打开所选 App。");
            return;
        }
        awaitWindow(SystemClock.elapsedRealtime() + 5000);
        if (target != null) handler.postDelayed(() -> finish("本轮手机屏幕操作已超时。"), 90_000);
    }

    private AccessibilityWindowInfo window() {
        if (target == null || SystemClock.elapsedRealtime() >= deadline) return null;
        return service.activeWindow(target.component().getPackageName());
    }

    private void awaitWindow(long until) {
        AccessibilityWindowInfo window = window();
        if (window != null) {
            Button button = new Button(service);
            button.setText("停止 Amadeus");
            button.setOnClickListener(view -> stop());
            WindowManager.LayoutParams layout = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
            layout.gravity = Gravity.TOP | Gravity.END;
            try {
                service.getSystemService(WindowManager.class).addView(button, layout);
                stopButton = button;
                capture(window);
            } catch (RuntimeException e) {
                finish("无法启动屏幕操作。");
            }
        } else if (SystemClock.elapsedRealtime() < until) {
            handler.postDelayed(() -> awaitWindow(until), 160);
        } else {
            finish("所选 App 的窗口未打开或受到系统保护。");
        }
    }

    void windowChanged() {
        if (stopButton != null && window() == null) finish("已离开所选 App 或进入受保护界面。");
    }

    private void step(JSONObject args) {
        AccessibilityWindowInfo current = window();
        if (current == null) {
            finish("已离开所选 App 或进入受保护界面。");
            return;
        }
        String action = args.optString("action");
        if ("observe".equals(action)) {
            capture(current);
            return;
        }
        Rect bounds = new Rect();
        current.getBoundsInScreen(bounds);
        if (frame == null || !frame.id().equals(args.optString("frame")) || frame.windowId() != current.getId() ||
            !frame.bounds().equals(bounds) || SystemClock.elapsedRealtime() - frame.observedAt() > 40_000) {
            respond("截图已失效。请先调用 observe 获取当前窗口。", true, null);
            return;
        }
        frame = null;
        try {
            switch (action) {
                case "tap", "swipe" -> gesture(action, args, bounds);
                case "text" -> {
                    AccessibilityNodeInfo root = current.getRoot();
                    AccessibilityNodeInfo field = root == null ? null : root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
                    String text = args.getString("text");
                    Bundle data = new Bundle();
                    data.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
                    settle(field != null && field.isEditable() && !field.isPassword() && !text.isEmpty() &&
                        text.length() <= 300 && field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, data));
                }
                case "back" -> settle(service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK));
                default -> settle(false);
            }
        } catch (JSONException | RuntimeException e) {
            settle(false);
        }
    }

    private void gesture(String action, JSONObject args, Rect bounds) throws JSONException {
        Path path = new Path();
        path.moveTo(position(args, "x", bounds.left, bounds.width()),
            position(args, "y", bounds.top, bounds.height()));
        boolean swipe = "swipe".equals(action);
        if (swipe) path.lineTo(position(args, "x2", bounds.left, bounds.width()),
            position(args, "y2", bounds.top, bounds.height()));
        var gesture = new GestureDescription.Builder()
            .addStroke(new GestureDescription.StrokeDescription(path, 0, swipe ? 420 : 60)).build();
        Reply request = pending;
        if (!service.dispatchGesture(gesture, new AccessibilityService.GestureResultCallback() {
            @Override public void onCompleted(GestureDescription gesture) {
                if (pending == request) settle(true);
            }
            @Override public void onCancelled(GestureDescription gesture) {
                if (pending == request) settle(false);
            }
        }, handler)) settle(false);
    }

    private static float position(JSONObject args, String key, int offset, int size) throws JSONException {
        int value = args.getInt(key);
        if (value < 0 || value > 999 || size <= 0) throw new IllegalArgumentException(key);
        return offset + value * (size - 1f) / 999f;
    }

    private void settle(boolean acted) {
        if (!acted) {
            respond("当前窗口无法执行该操作。", true, null);
            return;
        }
        handler.postDelayed(() -> {
            AccessibilityWindowInfo current = window();
            if (current != null) capture(current);
            else finish("操作已执行，屏幕已离开所选 App 或进入受保护界面。");
        }, 550);
    }

    private void capture(AccessibilityWindowInfo current) {
        Reply request = pending;
        int windowId = current.getId();
        Rect bounds = new Rect();
        current.getBoundsInScreen(bounds);
        frame = null;
        service.takeScreenshotOfWindow(windowId, worker, new AccessibilityService.TakeScreenshotCallback() {
            @Override public void onSuccess(AccessibilityService.ScreenshotResult result) {
                Shot shot = encode(result);
                handler.post(() -> {
                    if (pending != request) return;
                    AccessibilityWindowInfo latest = window();
                    Rect latestBounds = new Rect();
                    if (latest != null) latest.getBoundsInScreen(latestBounds);
                    if (shot == null || latest == null || latest.getId() != windowId || !bounds.equals(latestBounds)) {
                        finish("无法获取所选 App 的当前截图。");
                        return;
                    }
                    frame = new Frame(UUID.randomUUID().toString(), windowId, bounds, SystemClock.elapsedRealtime());
                    respond("frame=" + frame.id() + "，图片 " + shot.width() + "×" + shot.height(),
                        false, shot.data());
                });
            }

            @Override public void onFailure(int error) {
                handler.post(() -> {
                    if (pending != request) return;
                    if (error == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) {
                        respond("截图频率过高，请稍后重新调用 observe。", true, null);
                    } else {
                        finish("Android 无法截取这个窗口，窗口可能受到截图保护。");
                    }
                });
            }
        });
    }

    private static Shot encode(AccessibilityService.ScreenshotResult result) {
        Bitmap hardware = null, bitmap = null, scaled = null;
        try (HardwareBuffer buffer = result.getHardwareBuffer()) {
            hardware = Bitmap.wrapHardwareBuffer(buffer, result.getColorSpace());
            if (hardware == null) return null;
            bitmap = hardware.copy(Bitmap.Config.ARGB_8888, false);
            if (bitmap == null) return null;
            double ratio = Math.min(1.0, 1280.0 / Math.max(bitmap.getWidth(), bitmap.getHeight()));
            scaled = Bitmap.createScaledBitmap(bitmap, Math.max(1, (int) (bitmap.getWidth() * ratio)),
                Math.max(1, (int) (bitmap.getHeight() * ratio)), true);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            for (int quality : new int[]{78, 60, 42, 28, 15}) {
                bytes.reset();
                if (scaled.compress(Bitmap.CompressFormat.JPEG, quality, bytes) && bytes.size() <= 153_600) {
                    return new Shot(Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP),
                        scaled.getWidth(), scaled.getHeight());
                }
            }
            return null;
        } catch (RuntimeException e) {
            return null;
        } finally {
            if (scaled != null && scaled != bitmap) scaled.recycle();
            if (bitmap != null) bitmap.recycle();
            if (hardware != null) hardware.recycle();
        }
    }
}
