package org.projectamadeus.mobile;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.Rect;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.MimeTypeMap;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import android.window.BackEvent;
import android.window.OnBackAnimationCallback;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import com.journeyapps.barcodescanner.ScanIntentResult;
import com.journeyapps.barcodescanner.ScanOptions;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

public final class MainActivity extends Activity {
    private static final int WEB_MEDIA = 1;
    private static final int PICK_FILE = 2;
    private static final int SCAN_PAIRING = 3;
    private static final String ORIGIN_KEY = "origin";
    private LinearLayout root;
    private LinearLayout toolbar;
    private WebView web;
    private String origin;
    private SharedPreferences preferences;
    private PermissionRequest pendingPermission;
    private ValueCallback<Uri[]> pendingFiles;
    private OnBackInvokedCallback systemBack;
    private ConnectivityManager connectivity;
    private final ConnectivityManager.NetworkCallback networkCallback = new ConnectivityManager.NetworkCallback() {
        @Override
        public void onLinkPropertiesChanged(Network network, LinkProperties properties) {
            runOnUiThread(MainActivity.this::publishPhoneAddresses);
        }

        @Override
        public void onLost(Network network) {
            runOnUiThread(MainActivity.this::publishPhoneAddresses);
        }
    };
    private boolean trackLeftSwipe, consumeLeftSwipe;
    private float leftStartX, leftStartY;
    private boolean workspace;
    private int keyboardInset;
    private PhoneTools phoneTools;

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        preferences = getSharedPreferences("server", MODE_PRIVATE);
        connectivity = getSystemService(ConnectivityManager.class);
        phoneTools = new PhoneTools(this, this::inWorkspace);
        origin = preferences.getString(ORIGIN_KEY, null);
        if (origin == null) showServerPicker();
        else showWeb();
        registerBackNavigation();
    }

    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }

    private void setRoot() {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(16, 13, 15));
        if (Build.VERSION.SDK_INT >= 29 && Build.VERSION.SDK_INT < 34) {
            root.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) ->
                updateLegacyGestureArea());
        }
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets space = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                int ime = insets.getInsets(WindowInsets.Type.ime()).bottom;
                view.setPadding(space.left, space.top, space.right, workspace ? space.bottom : Math.max(space.bottom, ime));
                int overlap = workspace ? Math.max(0, ime - space.bottom) : 0;
                if (keyboardInset != overlap) {
                    keyboardInset = overlap;
                    publishKeyboardInset();
                }
                return new WindowInsets.Builder(insets)
                    .setInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout(), android.graphics.Insets.NONE)
                    .setInsets(WindowInsets.Type.ime(), android.graphics.Insets.of(0, 0, 0, overlap))
                    .build();
            });
        }
        setContentView(root);
    }

    private void showServerPicker() {
        destroyWeb();
        setRoot();
        updateToolbar(null);
        LinearLayout form = new LinearLayout(this);
        form.setPadding(dp(24), dp(20), dp(24), dp(20));
        form.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.addView(form, new LinearLayout.LayoutParams(-1, -2));
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.amadeus_logo_colored);
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        logo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams logoLayout = new LinearLayout.LayoutParams(dp(142), dp(97));
        logoLayout.gravity = Gravity.CENTER_HORIZONTAL;
        logoLayout.bottomMargin = dp(12);
        form.addView(logo, logoLayout);
        TextView title = new TextView(this);
        title.setText("连接 Amadeus");
        title.setTextSize(26);
        form.addView(title);
        TextView hint = new TextView(this);
        hint.setText("在 PC 网页「设置 → Android 设备」生成二维码。");
        hint.setPadding(0, dp(12), 0, dp(12));
        form.addView(hint);
        Button scan = new Button(this);
        scan.setText("扫码连接");
        scan.setOnClickListener(view -> scanPairing());
        form.addView(scan);
        EditText address = new EditText(this);
        address.setSingleLine(true);
        address.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        address.setHint("https://amadeus.example.com");
        address.setContentDescription("Amadeus HTTPS 地址");
        if (origin != null) address.setText(origin);
        form.addView(address);
        Button connect = new Button(this);
        connect.setText("连接");
        connect.setOnClickListener(view -> {
            String candidate = httpsOrigin(address.getText().toString().trim(), true);
            if (candidate == null) {
                address.setError("请输入 HTTPS 域名、IPv4 地址或带方括号的 IPv6 地址。");
                return;
            }
            connectTo(candidate, "");
        });
        form.addView(connect);
    }

    private void scanPairing() {
        ScanOptions options = new ScanOptions()
            .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
            .setPrompt("扫描 PC 上的 Amadeus 配对二维码")
            .setBeepEnabled(false)
            .setOrientationLocked(false);
        startActivityForResult(options.createScanIntent(this), SCAN_PAIRING);
    }

    private void usePairingQr(String contents) {
        try {
            if (contents != null && contents.length() <= 400) {
                URI url = new URI(contents);
                String candidate = httpsOrigin(contents, false);
                String fragment = url.getRawFragment();
                if (candidate != null && "/mobile".equals(url.getRawPath()) && url.getRawQuery() == null
                    && fragment != null && fragment.matches("pair=[A-Za-z0-9_-]{32}")) {
                    connectTo(candidate, "#" + fragment);
                    return;
                }
            }
        } catch (java.net.URISyntaxException ignored) {}
        toast("请扫描 PC 网页生成的 Amadeus 配对二维码。");
    }

    private void connectTo(String candidate, String fragment) {
        destroyWeb();
        if (origin != null && !origin.equals(candidate)) clearCookie(origin);
        origin = candidate;
        preferences.edit().putString(ORIGIN_KEY, origin).apply();
        showWeb(fragment);
    }

    private void showWeb() { showWeb(""); }

    private void showWeb(String fragment) {
        setRoot();
        LinearLayout bar = new LinearLayout(this);
        toolbar = bar;
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(12), 0, dp(4), 0);
        TextView title = new TextView(this);
        title.setText("Amadeus");
        title.setTextSize(16);
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        Button scan = new Button(this);
        scan.setText("扫码");
        scan.setOnClickListener(view -> scanPairing());
        bar.addView(scan);
        Button server = new Button(this);
        server.setText("服务器");
        server.setOnClickListener(view -> new AlertDialog.Builder(this)
            .setTitle("Amadeus 服务器").setMessage(origin)
            .setPositiveButton("重新连接", (dialog, which) -> web.loadUrl(origin + "/mobile"))
            .setNeutralButton("更换地址", (dialog, which) -> showServerPicker())
            .setNegativeButton("关闭", null).show());
        bar.addView(server);
        root.addView(bar);

        web = new WebView(this);
        root.addView(web, new LinearLayout.LayoutParams(-1, 0, 1));
        web.setBackgroundColor(Color.rgb(6, 6, 7));
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setMediaPlaybackRequiresUserGesture(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, false);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                if (web == view) {
                    phoneTools.closePort();
                    updateToolbar(url);
                }
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri target = request.getUrl();
                if (sameOrigin(target.toString())) return false;
                if (request.isForMainFrame() && request.hasGesture() && "https".equals(target.getScheme())) {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, target).addCategory(Intent.CATEGORY_BROWSABLE));
                    } catch (ActivityNotFoundException ignored) {
                        toast("没有可打开链接的浏览器。");
                    }
                }
                return true;
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) toast("无法连接服务器，请检查网络、地址和 HTTPS 证书。");
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (view == web && sameOrigin(url)) {
                    updateToolbar(url);
                    publishKeyboardInset();
                    publishPhoneAddresses();
                    if (workspaceUrl(url) && url.equals(view.getUrl())) phoneTools.bind(view, Uri.parse(origin));
                    CookieManager.getInstance().flush();
                }
            }

            @Override
            public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                showServerPicker();
                toast("网页进程已退出，请重新连接服务器。");
                return true;
            }
        });
        web.setWebChromeClient(new MobileChrome());
        web.loadUrl(origin + "/mobile" + fragment);
    }

    private boolean workspaceUrl(String url) {
        if (url == null || !sameOrigin(url)) return false;
        Uri page = Uri.parse(url);
        return "/".equals(page.getPath()) && "1".equals(page.getQueryParameter("mobile"));
    }

    private boolean inWorkspace() { return web != null && workspaceUrl(web.getUrl()); }

    private void updateToolbar(String url) {
        workspace = workspaceUrl(url);
        if (toolbar != null) toolbar.setVisibility(workspace ? View.GONE : View.VISIBLE);
        getWindow().setSoftInputMode(workspace && Build.VERSION.SDK_INT >= 30
            ? WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING : WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        root.requestApplyInsets();
        updateLegacyGestureArea();
    }

    private void publishKeyboardInset() {
        if (inWorkspace()) {
            web.evaluateJavascript("window.AmadeusViewport?.setKeyboardInset(" + keyboardInset + ")", null);
        }
    }

    private void publishPhoneAddresses() {
        if (!inWorkspace()) return;
        String name = Settings.Global.getString(getContentResolver(), "device_name");
        if (name == null || name.trim().isEmpty()) name = Build.MODEL;
        LinkedHashSet<String> addresses = new LinkedHashSet<>();
        String interfaceName = "";
        if (connectivity != null) {
            Network network = connectivity.getActiveNetwork();
            LinkProperties link = network == null ? null : connectivity.getLinkProperties(network);
            if (link != null) {
                if (link.getInterfaceName() != null) interfaceName = link.getInterfaceName();
                for (LinkAddress entry : link.getLinkAddresses()) {
                    InetAddress ip = entry.getAddress();
                    if (!ip.isLoopbackAddress() && !ip.isAnyLocalAddress() && !ip.isLinkLocalAddress()) {
                        addresses.add(ip.getHostAddress().split("%", 2)[0]);
                    }
                }
            }
        }
        try {
            JSONArray interfaces = new JSONArray();
            if (!interfaceName.isEmpty() || !addresses.isEmpty()) {
                interfaces.put(new JSONObject().put("name", interfaceName).put("addresses", new JSONArray(addresses)));
            }
            JSONObject report = new JSONObject().put("hostname", name).put("interfaces", interfaces);
            web.evaluateJavascript("if (window.AmadeusMobile?.setLocalNetwork) window.AmadeusMobile.setLocalNetwork("
                + report + "); else window.AmadeusMobile?.setLocalAddresses(" + new JSONArray(addresses) + ")", null);
        } catch (JSONException ignored) {}
    }

    private void openWorkspaceMenu() {
        if (inWorkspace()) web.evaluateJavascript("window.AmadeusNavigation?.openMenu()", null);
    }

    private void navigateBack() {
        if (inWorkspace()) web.evaluateJavascript("window.AmadeusNavigation?.back()", null);
        else if (web != null) showServerPicker();
    }

    private void registerBackNavigation() {
        if (Build.VERSION.SDK_INT >= 34) {
            systemBack = new OnBackAnimationCallback() {
                private boolean fromLeft;

                @Override public void onBackStarted(BackEvent event) {
                    fromLeft = event.getSwipeEdge() == BackEvent.EDGE_LEFT;
                }
                @Override public void onBackCancelled() { fromLeft = false; }
                @Override public void onBackInvoked() {
                    if (fromLeft && inWorkspace()) openWorkspaceMenu();
                    else navigateBack();
                    fromLeft = false;
                }
            };
        } else if (Build.VERSION.SDK_INT >= 33) {
            systemBack = this::navigateBack;
        }
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT, systemBack);
        }
    }

    @Override public void onBackPressed() { navigateBack(); }

    private void updateLegacyGestureArea() {
        if (Build.VERSION.SDK_INT < 29 || Build.VERSION.SDK_INT >= 34 || root == null) return;
        int height = root.getHeight();
        int top = Math.max(0, (height - dp(200)) / 2);
        root.setSystemGestureExclusionRects(inWorkspace() && height > 0
            ? Collections.singletonList(new Rect(0, top, dp(24), Math.min(height, top + dp(200))))
            : Collections.emptyList());
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        if (Build.VERSION.SDK_INT >= 34 || !inWorkspace()) return super.dispatchTouchEvent(event);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                leftStartX = event.getX();
                leftStartY = event.getY();
                trackLeftSwipe = leftStartX < dp(24);
                consumeLeftSwipe = false;
                break;
            case MotionEvent.ACTION_MOVE:
                if (consumeLeftSwipe) return true;
                if (!trackLeftSwipe) break;
                float horizontal = event.getX() - leftStartX;
                float vertical = Math.abs(event.getY() - leftStartY);
                if (vertical > dp(26) && vertical > horizontal) trackLeftSwipe = false;
                else if (horizontal > dp(44) && horizontal > 1.5f * vertical) {
                    MotionEvent cancel = MotionEvent.obtain(event);
                    cancel.setAction(MotionEvent.ACTION_CANCEL);
                    super.dispatchTouchEvent(cancel);
                    cancel.recycle();
                    consumeLeftSwipe = true;
                    openWorkspaceMenu();
                    return true;
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                boolean consumed = consumeLeftSwipe;
                trackLeftSwipe = consumeLeftSwipe = false;
                if (consumed) return true;
                break;
            default:
                trackLeftSwipe = false;
        }
        return super.dispatchTouchEvent(event);
    }

    private class MobileChrome extends WebChromeClient {
        @Override
        public void onPermissionRequest(PermissionRequest request) {
            if (!sameOrigin(request.getOrigin().toString()) || web == null || !sameOrigin(web.getUrl())
                || pendingPermission != null) {
                request.deny();
                return;
            }
            Set<String> missing = new LinkedHashSet<>();
            for (String resource : request.getResources()) {
                String permission = androidPermission(resource);
                if (permission != null && checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
                    missing.add(permission);
                }
            }
            if (missing.isEmpty()) finishPermission(request);
            else {
                pendingPermission = request;
                requestPermissions(missing.toArray(new String[0]), WEB_MEDIA);
            }
        }

        @Override
        public void onPermissionRequestCanceled(PermissionRequest request) {
            if (pendingPermission == request) pendingPermission = null;
        }

        @Override
        public boolean onShowFileChooser(WebView from, ValueCallback<Uri[]> callback, FileChooserParams params) {
            if (from != web || !sameOrigin(from.getUrl()) || pendingFiles != null) {
                callback.onReceiveValue(null);
                return true;
            }
            Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE);
            Set<String> types = new LinkedHashSet<>();
            for (String value : params.getAcceptTypes()) {
                for (String entry : value.split(",")) {
                    String type = entry.trim().toLowerCase(Locale.ROOT);
                    if (type.startsWith(".")) {
                        type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(type.substring(1));
                    }
                    if (type != null && type.contains("/")) types.add(type);
                }
            }
            picker.setType(types.size() == 1 ? types.iterator().next() : "*/*");
            if (types.size() > 1) picker.putExtra(Intent.EXTRA_MIME_TYPES, types.toArray(new String[0]));
            picker.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE);
            ResolveInfo systemPicker = getPackageManager().resolveActivity(picker, PackageManager.MATCH_SYSTEM_ONLY);
            if (systemPicker != null && systemPicker.activityInfo != null) {
                picker.setPackage(systemPicker.activityInfo.packageName);
                try {
                    pendingFiles = callback;
                    startActivityForResult(picker, PICK_FILE);
                    return true;
                } catch (ActivityNotFoundException ignored) {
                    pendingFiles = null;
                }
            }
            toast("系统文件选择器不可用。");
            callback.onReceiveValue(null);
            return true;
        }
    }

    private static String androidPermission(String resource) {
        if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resource)) return Manifest.permission.RECORD_AUDIO;
        if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(resource)) return Manifest.permission.CAMERA;
        return null;
    }

    private void finishPermission(PermissionRequest request) {
        ArrayList<String> allowed = new ArrayList<>();
        for (String resource : request.getResources()) {
            String permission = androidPermission(resource);
            if (permission != null && checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) {
                allowed.add(resource);
            }
        }
        if (allowed.isEmpty() || web == null || !sameOrigin(web.getUrl())) request.deny();
        else request.grant(allowed.toArray(new String[0]));
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(code, permissions, grants);
        if (code == PhoneTools.PERMISSION_REQUEST) phoneTools.onPermissionsResult(grants);
        if (code == WEB_MEDIA && pendingPermission != null) {
            PermissionRequest request = pendingPermission;
            pendingPermission = null;
            finishPermission(request);
        }
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code == SCAN_PAIRING) {
            if (result == RESULT_OK && data != null) {
                usePairingQr(ScanIntentResult.parseActivityResult(result, data).getContents());
            }
            return;
        }
        if (code != PICK_FILE || pendingFiles == null) return;
        ValueCallback<Uri[]> callback = pendingFiles;
        pendingFiles = null;
        ArrayList<Uri> chosen = new ArrayList<>();
        if (result == RESULT_OK && data != null && web != null && sameOrigin(web.getUrl())) {
            ClipData clip = data.getClipData();
            if (clip != null) {
                for (int index = 0; index < clip.getItemCount() && index < 20; index++) {
                    addFile(chosen, clip.getItemAt(index).getUri());
                }
            } else addFile(chosen, data.getData());
        }
        callback.onReceiveValue(chosen.isEmpty() ? null : chosen.toArray(new Uri[0]));
    }

    private void addFile(ArrayList<Uri> chosen, Uri uri) {
        if (uri != null && "content".equals(uri.getScheme()) && checkUriPermission(
            uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION)
            == PackageManager.PERMISSION_GRANTED) chosen.add(uri);
    }

    private static String httpsOrigin(String value, boolean addressOnly) {
        try {
            URI url = new URI(value);
            String host = url.getHost();
            int port = url.getPort();
            if (!"https".equalsIgnoreCase(url.getScheme()) || host == null || url.getUserInfo() != null
                || port == 0 || port > 65535) return null;
            if (addressOnly && ((!url.getRawPath().isEmpty() && !"/".equals(url.getRawPath()))
                || url.getRawQuery() != null || url.getRawFragment() != null)) return null;
            host = host.toLowerCase(Locale.ROOT);
            if (host.startsWith("[") && host.endsWith("]") && !host.contains("%")) {
                InetAddress ip = InetAddress.getByName(host);
                if (!(ip instanceof Inet6Address)) return null;
                host = "[" + ip.getHostAddress() + "]";
            } else if (host.matches("(?:.*\\.)?(?:[0-9]+|0x[0-9a-f]*)")) {
                if (!validIpv4(host)) return null;
            } else if (host.length() > 253
                || !host.matches("(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)*[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")) {
                return null;
            }
            return "https://" + host + ((port < 0 || port == 443) ? "" : ":" + port);
        } catch (Exception ignored) { return null; }
    }

    private static boolean validIpv4(String host) {
        String[] octets = host.split("\\.", -1);
        if (octets.length != 4) return false;
        for (String octet : octets) {
            if (!octet.matches("0|[1-9][0-9]{0,2}") || Integer.parseInt(octet) > 255) return false;
        }
        return true;
    }

    private boolean sameOrigin(String value) {
        return value != null && origin != null && origin.equals(httpsOrigin(value, false));
    }

    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_LONG).show(); }

    private void clearCookie(String server) {
        CookieManager cookies = CookieManager.getInstance();
        cookies.setCookie(server, "__Host-amadeus_mobile=; Path=/; Max-Age=0; Secure; HttpOnly; SameSite=Strict",
            ignored -> cookies.flush());
    }

    private void destroyWeb() {
        phoneTools.closePort();
        if (pendingPermission != null) {
            pendingPermission.deny();
            pendingPermission = null;
        }
        if (pendingFiles != null) {
            pendingFiles.onReceiveValue(null);
            pendingFiles = null;
        }
        if (web == null) return;
        web.stopLoading();
        root.removeView(web);
        web.destroy();
        web = null;
        toolbar = null;
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (connectivity != null) connectivity.registerDefaultNetworkCallback(networkCallback);
        publishPhoneAddresses();
    }

    @Override
    protected void onResume() {
        super.onResume();
        phoneTools.publishPermissions();
    }

    @Override
    protected void onStop() {
        super.onStop();
        phoneTools.cancelActive();
        if (connectivity != null) connectivity.unregisterNetworkCallback(networkCallback);
        if (web != null && sameOrigin(web.getUrl())) {
            web.evaluateJavascript("window.AmadeusMobile?.hangup()", null);
            CookieManager.getInstance().flush();
        }
    }

    @Override
    protected void onDestroy() {
        if (Build.VERSION.SDK_INT >= 33 && systemBack != null) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(systemBack);
        }
        destroyWeb();
        phoneTools.destroy();
        super.onDestroy();
    }
}
