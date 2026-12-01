package ru.uroki.widget;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;

/**
 * Открывает настоящий сайт BilimClass. Пользователь входит и открывает «Дневник»,
 * а приложение подсматривает, какими запросами сайт получает расписание, и запоминает их.
 */
public class LoginActivity extends Activity {

    private static final String SITE = "https://www.bilimclass.kz";
    private static final String DUMP =
            "(function(){var o={};for(var i=0;i<localStorage.length;i++){var k=localStorage.key(i);"
          + "o[k]=localStorage.getItem(k);}return JSON.stringify(o);})()";

    /** Перехват XHR и fetch на странице: отдаём приложению адрес, заголовки и ответ. */
    private static final String HOOK = "(function(){if(window.__uroki)return;window.__uroki=1;"
          + "function want(u){return /bilimclass\\.kz/.test(u)&&/api|service/.test(u);}"
          + "function send(u,h,st,b){try{Uroki.capture(String(u),JSON.stringify(h||{}),st|0,String(b||''));}catch(e){}}"
          + "var O=XMLHttpRequest.prototype.open,S=XMLHttpRequest.prototype.send,H=XMLHttpRequest.prototype.setRequestHeader;"
          + "XMLHttpRequest.prototype.open=function(m,u){this.__u=u;this.__h={};return O.apply(this,arguments);};"
          + "XMLHttpRequest.prototype.setRequestHeader=function(k,v){if(this.__h)this.__h[k]=v;return H.apply(this,arguments);};"
          + "XMLHttpRequest.prototype.send=function(){var x=this;x.addEventListener('load',function(){"
          + "var u=x.responseURL||x.__u;if(want(u)){var b='';try{b=(x.responseType===''||x.responseType==='text')?x.responseText:JSON.stringify(x.response);}catch(e){}"
          + "send(u,x.__h,x.status,b);}});return S.apply(this,arguments);};"
          + "if(window.fetch){var F=window.fetch;window.fetch=function(i,o){var u=(typeof i==='string')?i:(i&&i.url);"
          + "var h={};try{var hh=(o&&o.headers)||(i&&i.headers);if(hh){if(hh.forEach)hh.forEach(function(v,k){h[k]=v;});else for(var k in hh)h[k]=hh[k];}}catch(e){}"
          + "return F.apply(this,arguments).then(function(r){if(want(u)){r.clone().text().then(function(t){send(u,h,r.status,t);});}return r;});};}"
          + "})();";

    private WebView web;
    private TextView banner;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean done;

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (done) return;
            web.evaluateJavascript(HOOK, null);
            web.evaluateJavascript(DUMP, value -> {
                if (done || value == null || "null".equals(value)) return;
                try {
                    String storage = new JSONArray("[" + value + "]").getString(0);
                    if (storage.length() > 2 && !Bilim.isConnected(LoginActivity.this)) {
                        String cookies = CookieManager.getInstance().getCookie(SITE);
                        if (Bilim.saveFromWeb(LoginActivity.this, storage, cookies) == null) {
                            banner.setText("Вход выполнен ✓  Теперь открой на сайте «Дневник» (расписание на неделю) — "
                                    + "приложение запомнит его и закроет это окно.");
                        }
                    }
                } catch (Exception ignored) { }
            });
            handler.postDelayed(this, 1500);
        }
    };

    private class Bridge {
        @JavascriptInterface
        public void capture(String url, String headers, int status, String body) {
            if (done) return;
            boolean ok = Bilim.onCaptured(LoginActivity.this, url, headers, status, body);
            if (ok) {
                handler.post(() -> {
                    if (done) return;
                    done = true;
                    Toast.makeText(LoginActivity.this, "Расписание получено ✓", Toast.LENGTH_SHORT).show();
                    setResult(RESULT_OK);
                    finish();
                });
            }
        }
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setTitle("BilimClass");

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        banner = new TextView(this);
        banner.setBackgroundColor(0xFF1B2140);
        banner.setTextColor(0xFFFFFFFF);
        banner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        int p = Math.round(12 * getResources().getDisplayMetrics().density);
        banner.setPadding(p, p, p, p);
        banner.setText(Bilim.isConnected(this)
                ? "Открой на сайте «Дневник» (расписание на неделю) — приложение запомнит его и закроет это окно."
                : "1) Войди в BilimClass.  2) Открой «Дневник» с расписанием на неделю. Окно закроется само.");
        root.addView(banner);

        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.addJavascriptInterface(new Bridge(), "Uroki");
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageStarted(WebView v, String url, Bitmap icon) { v.evaluateJavascript(HOOK, null); }
            @Override public void onPageFinished(WebView v, String url) { v.evaluateJavascript(HOOK, null); }
        });
        root.addView(web, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
        web.loadUrl(Bilim.isConnected(this) ? SITE : SITE + "/login");
        handler.postDelayed(poll, 1000);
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
