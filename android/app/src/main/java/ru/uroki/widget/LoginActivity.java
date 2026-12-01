package ru.uroki.widget;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.webkit.CookieManager;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONArray;

/** Открывает настоящую страницу входа BilimClass и забирает сессию после входа. */
public class LoginActivity extends Activity {

    private static final String SITE = "https://www.bilimclass.kz";
    private static final String DUMP =
            "(function(){var o={};for(var i=0;i<localStorage.length;i++){var k=localStorage.key(i);"
          + "o[k]=localStorage.getItem(k);}return JSON.stringify(o);})()";

    private WebView web;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean done;

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (done) return;
            web.evaluateJavascript(DUMP, value -> {
                if (done || value == null || "null".equals(value)) return;
                try {
                    String storage = new JSONArray("[" + value + "]").getString(0);
                    if (storage.length() > 2) {
                        String cookies = CookieManager.getInstance().getCookie(SITE);
                        String err = Bilim.saveFromWeb(LoginActivity.this, storage, cookies);
                        if (err == null) {
                            done = true;
                            Toast.makeText(LoginActivity.this, "BilimClass подключён", Toast.LENGTH_SHORT).show();
                            setResult(RESULT_OK);
                            finish();
                            return;
                        }
                    }
                } catch (Exception ignored) { }
            });
            handler.postDelayed(this, 1500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setTitle("Вход в BilimClass");
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.setWebViewClient(new WebViewClient());
        setContentView(web);
        web.loadUrl(SITE + "/login");
        handler.postDelayed(poll, 2000);
    }

    @Override
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack(); else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        done = true;
        handler.removeCallbacks(poll);
        web.destroy();
        super.onDestroy();
    }
}
