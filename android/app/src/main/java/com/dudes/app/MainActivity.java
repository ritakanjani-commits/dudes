package com.dudes.app;

import android.Manifest;
import android.app.NotificationManager;
import android.annotation.SuppressLint;
import android.content.ClipData;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends AppCompatActivity {
    private static final int PERMISSION_REQUEST_CODE = 1001;
    private static final int FILE_CHOOSER_REQUEST_CODE = 1002;
    private ValueCallback<Uri[]> fileUploadCallback;
    private static final String APP_URL = "https://ritakanjani-commits.github.io/dudes/";
    private static final String SECRET_EXPRESSION = "2412+2412";

    private FrameLayout rootLayout;
    private LinearLayout calculatorLayout;
    private WebView webView;
    private boolean webLoaded = false;
    private boolean skipNextLock = false;
    public static volatile boolean isForeground = false;

    private TextView exprView;
    private TextView resultView;
    private String currentExpr = "";
    private boolean justEvaluated = false;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        getWindow().setStatusBarColor(Color.parseColor("#F5F6F8"));
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);

        rootLayout = new FrameLayout(this);
        rootLayout.setBackgroundColor(Color.parseColor("#F5F6F8"));

        calculatorLayout = buildCalculatorView();
        webView = buildWebView();
        webView.setVisibility(View.GONE);

        rootLayout.addView(calculatorLayout, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        rootLayout.addView(webView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        setContentView(rootLayout);

        SharedPreferences prefs = getSharedPreferences(DudesNotifyService.PREFS_NAME, MODE_PRIVATE);
        String savedPhone = prefs.getString(DudesNotifyService.KEY_PHONE, null);
        if (savedPhone != null && !savedPhone.isEmpty()) {
            ContextCompat.startForegroundService(this, new Intent(this, DudesNotifyService.class));
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && (intent.getBooleanExtra("from_notif", false) || Intent.ACTION_MAIN.equals(intent.getAction()))) {
            lockToCalculator(true);
        }
        clearAlertNotifications();
    }

    private void clearAlertNotifications() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.cancel(DudesNotifyService.MSG_NOTIF_ID);
        }
    }

    private void lockToCalculator(boolean resetToHome) {
        currentExpr = "";
        justEvaluated = false;
        exprView.setText("");
        resultView.setText("0");
        if (resetToHome && webLoaded) {
            webView.evaluateJavascript(
                "(function(){try{if(typeof closeStatusViewer==='function')closeStatusViewer();if(typeof closeModal==='function'){closeModal('statusModal');closeModal('settingsModal');}if(typeof exitChat==='function'&&document.getElementById('chatScreen')&&document.getElementById('chatScreen').classList.contains('active'))exitChat();if(typeof wipeAllChats==='function'){wipeAllChats();if(typeof renderChatsList==='function')renderChatsList();}}catch(e){}})();",
                null
            );
        }
        webView.setVisibility(View.GONE);
        calculatorLayout.setVisibility(View.VISIBLE);
        getWindow().setStatusBarColor(Color.parseColor("#F5F6F8"));
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
    }

    @Override
    protected void onResume() {
        super.onResume();
        isForeground = true;
        skipNextLock = false;
        clearAlertNotifications();
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (!isChangingConfigurations() && !skipNextLock && webView != null && webView.getVisibility() == View.VISIBLE) {
            lockToCalculator(true);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        isForeground = false;
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (!isChangingConfigurations() && !skipNextLock && webView != null && webView.getVisibility() == View.VISIBLE) {
            lockToCalculator(true);
        }
    }

    private LinearLayout buildCalculatorView() {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setBackgroundColor(Color.parseColor("#F5F6F8"));
        int pad = dp(16);
        container.setPadding(pad, dp(32), pad, dp(20));

        LinearLayout displayBox = new LinearLayout(this);
        displayBox.setOrientation(LinearLayout.VERTICAL);
        displayBox.setGravity(Gravity.BOTTOM | Gravity.END);
        LinearLayout.LayoutParams displayParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1.3f);
        displayBox.setPadding(dp(8), dp(16), dp(8), dp(20));

        exprView = new TextView(this);
        exprView.setText("");
        exprView.setTextColor(Color.parseColor("#6B7280"));
        exprView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        exprView.setGravity(Gravity.END);
        exprView.setSingleLine(false);
        exprView.setMaxLines(2);

        resultView = new TextView(this);
        resultView.setText("0");
        resultView.setTextColor(Color.parseColor("#111827"));
        resultView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 54);
        resultView.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        resultView.setGravity(Gravity.END);
        resultView.setSingleLine(true);

        displayBox.addView(exprView);
        displayBox.addView(resultView);
        container.addView(displayBox, displayParams);

        String[][] rows = {
                {"C", "⌫", "%", "÷"},
                {"7", "8", "9", "×"},
                {"4", "5", "6", "-"},
                {"1", "2", "3", "+"},
                {"00", "0", ".", "="}
        };

        for (String[] row : rows) {
            LinearLayout rowLayout = new LinearLayout(this);
            rowLayout.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 0.8f);
            rowParams.setMargins(0, dp(6), 0, dp(6));

            for (String label : row) {
                Button btn = createCalcButton(label);
                LinearLayout.LayoutParams btnParams = new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
                btnParams.setMargins(dp(6), 0, dp(6), 0);
                rowLayout.addView(btn, btnParams);
            }
            container.addView(rowLayout, rowParams);
        }

        return container;
    }

    private Button createCalcButton(final String label) {
        Button btn = new Button(this);
        btn.setText(label);
        btn.setAllCaps(false);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        btn.setStateListAnimator(null);

        int bgColor;
        int textColor;
        int strokeColor = Color.TRANSPARENT;
        if ("=".equals(label)) {
            bgColor = Color.parseColor("#FF9500");
            textColor = Color.WHITE;
        } else if ("÷".equals(label) || "×".equals(label) || "-".equals(label) || "+".equals(label)) {
            bgColor = Color.parseColor("#FFF4E5");
            textColor = Color.parseColor("#EA580C");
        } else if ("C".equals(label) || "⌫".equals(label) || "%".equals(label)) {
            bgColor = Color.parseColor("#E5E7EB");
            textColor = Color.parseColor("#1F2937");
        } else {
            bgColor = Color.WHITE;
            textColor = Color.parseColor("#111827");
            strokeColor = Color.parseColor("#E5E7EB");
        }

        GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.RECTANGLE);
        shape.setCornerRadius(dp(24));
        shape.setColor(bgColor);
        if (strokeColor != Color.TRANSPARENT) {
            shape.setStroke(dp(1), strokeColor);
        }
        btn.setBackground(shape);
        btn.setTextColor(textColor);

        btn.setOnClickListener(v -> onCalcKey(label));
        return btn;
    }

    private void onCalcKey(String key) {
        if ("C".equals(key)) {
            currentExpr = "";
            justEvaluated = false;
            exprView.setText("");
            resultView.setText("0");
            return;
        }

        if ("⌫".equals(key)) {
            if (justEvaluated) {
                currentExpr = "";
                justEvaluated = false;
                exprView.setText("");
                resultView.setText("0");
                return;
            }
            if (!currentExpr.isEmpty()) {
                currentExpr = currentExpr.substring(0, currentExpr.length() - 1);
                resultView.setText(currentExpr.isEmpty() ? "0" : currentExpr);
            }
            return;
        }

        if ("=".equals(key)) {
            String normalized = currentExpr.replace(" ", "").replace("×", "*").replace("÷", "/");
            if (SECRET_EXPRESSION.equals(normalized)) {
                openDudes();
                return;
            }
            if (normalized.isEmpty()) {
                return;
            }
            exprView.setText(currentExpr + " =");
            String eval = evaluateExpression(normalized);
            resultView.setText(eval);
            currentExpr = "Error".equals(eval) ? "" : eval;
            justEvaluated = true;
            return;
        }

        boolean isOperator = "+".equals(key) || "-".equals(key) || "×".equals(key) || "÷".equals(key) || "%".equals(key);
        if (justEvaluated) {
            if (!isOperator) {
                currentExpr = "";
                exprView.setText("");
            }
            justEvaluated = false;
        }

        if (isOperator && !"%".equals(key)) {
            if (currentExpr.isEmpty()) {
                if ("-".equals(key)) {
                    currentExpr = "-";
                }
            } else {
                char last = currentExpr.charAt(currentExpr.length() - 1);
                if (last == '+' || last == '-' || last == '×' || last == '÷') {
                    currentExpr = currentExpr.substring(0, currentExpr.length() - 1) + key;
                } else {
                    currentExpr += key;
                }
            }
        } else {
            if (".".equals(key)) {
                int lastOp = Math.max(
                        Math.max(currentExpr.lastIndexOf('+'), currentExpr.lastIndexOf('-')),
                        Math.max(currentExpr.lastIndexOf('×'), currentExpr.lastIndexOf('÷'))
                );
                String tail = currentExpr.substring(lastOp + 1);
                if (tail.contains(".")) {
                    return;
                }
                if (tail.isEmpty()) {
                    currentExpr += "0";
                }
            }
            currentExpr += key;
        }

        resultView.setText(currentExpr.isEmpty() ? "0" : currentExpr);
    }

    private void openDudes() {
        currentExpr = "";
        justEvaluated = false;
        exprView.setText("");
        resultView.setText("0");

        getWindow().setStatusBarColor(Color.parseColor("#0b141a"));
        getWindow().getDecorView().setSystemUiVisibility(0);

        calculatorLayout.setVisibility(View.GONE);
        webView.setVisibility(View.VISIBLE);
        requestRuntimePermissions();
        if (!webLoaded) {
            webView.loadUrl(APP_URL);
            webLoaded = true;
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private WebView buildWebView() {
        WebView wv = new WebView(this);
        wv.setBackgroundColor(Color.parseColor("#0b141a"));

        WebSettings settings = wv.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(true);
        settings.setCacheMode(WebSettings.LOAD_NO_CACHE);

        wv.addJavascriptInterface(new AndroidBridge(), "AndroidBridge");
        wv.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                view.evaluateJavascript(
                    "(function(){try{var m=JSON.parse(localStorage.getItem('dudes_me')||'null');var mb=localStorage.getItem('dudes_members')||'{}';if(m&&m.phone&&window.AndroidBridge){window.AndroidBridge.setUser(m.phone,mb);}}catch(e){}})();",
                    null
                );
            }
        });
        wv.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView webView, ValueCallback<Uri[]> filePathCallback, FileChooserParams fileChooserParams) {
                if (fileUploadCallback != null) {
                    fileUploadCallback.onReceiveValue(null);
                    fileUploadCallback = null;
                }
                fileUploadCallback = filePathCallback;
                try {
                    Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    intent.setType("*/*");
                    String[] acceptTypes = fileChooserParams != null ? fileChooserParams.getAcceptTypes() : null;
                    if (acceptTypes != null && acceptTypes.length > 0) {
                        String joined = String.join(",", acceptTypes);
                        if (joined.contains("image") && joined.contains("video")) {
                            intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"});
                        } else if (joined.contains("image")) {
                            intent.setType("image/*");
                        } else if (joined.contains("video")) {
                            intent.setType("video/*");
                        }
                    }
                    skipNextLock = true;
                    startActivityForResult(Intent.createChooser(intent, "Select Media"), FILE_CHOOSER_REQUEST_CODE);
                    return true;
                } catch (Exception e) {
                    skipNextLock = false;
                    fileUploadCallback = null;
                    return false;
                }
            }

            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                runOnUiThread(() -> {
                    List<String> granted = new ArrayList<>();
                    for (String res : request.getResources()) {
                        if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(res) ||
                            PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(res)) {
                            granted.add(res);
                        }
                    }
                    if (!granted.isEmpty()) {
                        request.grant(granted.toArray(new String[0]));
                    } else {
                        request.deny();
                    }
                });
            }
        });
        return wv;
    }

    private void requestRuntimePermissions() {
        List<String> needed = new ArrayList<>();
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.CAMERA);
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.RECORD_AUDIO);
        }
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (!needed.isEmpty()) {
            skipNextLock = true;
            ActivityCompat.requestPermissions(this, needed.toArray(new String[0]), PERMISSION_REQUEST_CODE);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == FILE_CHOOSER_REQUEST_CODE) {
            if (fileUploadCallback == null) return;
            Uri[] results = null;
            if (resultCode == RESULT_OK && data != null) {
                String dataString = data.getDataString();
                ClipData clipData = data.getClipData();
                if (clipData != null) {
                    results = new Uri[clipData.getItemCount()];
                    for (int i = 0; i < clipData.getItemCount(); i++) {
                        results[i] = clipData.getItemAt(i).getUri();
                    }
                } else if (dataString != null) {
                    results = new Uri[]{Uri.parse(dataString)};
                }
            }
            fileUploadCallback.onReceiveValue(results);
            fileUploadCallback = null;
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
    }

    @Override
    public void onBackPressed() {
        if (webView.getVisibility() == View.VISIBLE) {
            webView.evaluateJavascript(
                "(function(){try{" +
                "var sv=document.getElementById('statusViewer');" +
                "if(sv&&sv.classList.contains('active')){if(typeof closeStatusViewer==='function')closeStatusViewer();return true;}" +
                "var sm=document.getElementById('statusModal');" +
                "if(sm&&sm.classList.contains('active')){if(typeof closeModal==='function')closeModal('statusModal');return true;}" +
                "var setm=document.getElementById('settingsModal');" +
                "if(setm&&setm.classList.contains('active')){if(typeof closeModal==='function')closeModal('settingsModal');return true;}" +
                "var cs=document.getElementById('chatScreen');" +
                "if(cs&&cs.classList.contains('active')){if(typeof exitChat==='function')exitChat();return true;}" +
                "}catch(e){}return false;})();",
                value -> {
                    if ("true".equals(value)) {
                        return;
                    }
                    if (webView.canGoBack()) {
                        webView.goBack();
                    } else {
                        lockToCalculator(false);
                    }
                }
            );
        } else {
            super.onBackPressed();
        }
    }

    private int dp(int value) {
        return (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics());
    }

    private String evaluateExpression(final String expr) {
        try {
            double value = new Object() {
                int pos = -1, ch;

                void nextChar() {
                    ch = (++pos < expr.length()) ? expr.charAt(pos) : -1;
                }

                boolean eat(int charToEat) {
                    while (ch == ' ') nextChar();
                    if (ch == charToEat) {
                        nextChar();
                        return true;
                    }
                    return false;
                }

                double parse() {
                    nextChar();
                    double x = parseExpression();
                    if (pos < expr.length()) throw new RuntimeException("Unexpected");
                    return x;
                }

                double parseExpression() {
                    double x = parseTerm();
                    for (;;) {
                        if (eat('+')) x += parseTerm();
                        else if (eat('-')) x -= parseTerm();
                        else return x;
                    }
                }

                double parseTerm() {
                    double x = parseFactor();
                    for (;;) {
                        if (eat('*')) x *= parseFactor();
                        else if (eat('/')) {
                            double d = parseFactor();
                            if (d == 0) throw new ArithmeticException("Div0");
                            x /= d;
                        } else return x;
                    }
                }

                double parseFactor() {
                    if (eat('+')) return parseFactor();
                    if (eat('-')) return -parseFactor();
                    double x;
                    int startPos = this.pos;
                    if ((ch >= '0' && ch <= '9') || ch == '.') {
                        while ((ch >= '0' && ch <= '9') || ch == '.') nextChar();
                        x = Double.parseDouble(expr.substring(startPos, this.pos));
                    } else {
                        throw new RuntimeException("Unexpected");
                    }
                    while (eat('%')) {
                        x /= 100.0;
                    }
                    return x;
                }
            }.parse();

            if (Double.isNaN(value) || Double.isInfinite(value)) {
                return "Error";
            }
            BigDecimal bd = BigDecimal.valueOf(value).setScale(10, RoundingMode.HALF_UP).stripTrailingZeros();
            return bd.toPlainString();
        } catch (Exception e) {
            return "Error";
        }
    }

    public class AndroidBridge {
        @JavascriptInterface
        public void setUser(String phone, String membersJson) {
            SharedPreferences prefs = getSharedPreferences(DudesNotifyService.PREFS_NAME, MODE_PRIVATE);
            prefs.edit()
                    .putString(DudesNotifyService.KEY_PHONE, phone)
                    .putString(DudesNotifyService.KEY_MEMBERS, membersJson != null ? membersJson : "{}")
                    .apply();
            ContextCompat.startForegroundService(MainActivity.this, new Intent(MainActivity.this, DudesNotifyService.class));
        }

        @JavascriptInterface
        public void clearUser() {
            SharedPreferences prefs = getSharedPreferences(DudesNotifyService.PREFS_NAME, MODE_PRIVATE);
            prefs.edit().remove(DudesNotifyService.KEY_PHONE).apply();
            stopService(new Intent(MainActivity.this, DudesNotifyService.class));
        }
    }
}
