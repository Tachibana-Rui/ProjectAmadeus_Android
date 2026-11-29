package org.projectamadeus.mobile;

import android.accessibilityservice.AccessibilityService;
import android.app.KeyguardManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

public final class PhoneAccessibilityService extends AccessibilityService {
    private static PhoneAccessibilityService current;
    private PhoneScreen screen;

    static PhoneAccessibilityService connected() { return current; }

    @Override protected void onServiceConnected() { current = this; }

    void observe(PhoneScreen owner) { screen = owner; }

    AccessibilityWindowInfo activeWindow(String packageName) {
        KeyguardManager keyguard = getSystemService(KeyguardManager.class);
        if (keyguard != null && keyguard.isKeyguardLocked()) return null;
        AccessibilityWindowInfo focusedApp = null;
        boolean keyboardActive = false;
        for (AccessibilityWindowInfo window : getWindows()) {
            int type = window.getType();
            if (type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) continue;
            if (type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                keyboardActive |= window.isActive();
                continue;
            }
            if (window.isActive()) return eligible(window, packageName);
            if (type == AccessibilityWindowInfo.TYPE_APPLICATION && window.isFocused()) focusedApp = window;
        }
        return keyboardActive ? eligible(focusedApp, packageName) : null;
    }

    private AccessibilityWindowInfo eligible(AccessibilityWindowInfo window, String packageName) {
        if (window == null || window.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) return null;
        AccessibilityNodeInfo root = window.getRoot();
        CharSequence owner = root == null ? null : root.getPackageName();
        if (owner == null || !packageName.contentEquals(owner)) return null;
        AccessibilityNodeInfo input = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        return input != null && input.isPassword() ? null : window;
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (screen != null) screen.windowChanged();
    }

    @Override public void onInterrupt() {
        if (screen != null) screen.stop();
    }

    @Override public void onDestroy() {
        onInterrupt();
        if (current == this) current = null;
        super.onDestroy();
    }
}
