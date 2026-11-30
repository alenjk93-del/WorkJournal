package com.ngo.workjournal;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Bundle;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.Toast;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Журнал работ 1.1.0 — учёт рабочего времени и заработка:
 * объект → работы → дни, старт/стоп по времени телефона,
 * ₽/день и ₽/час на одного, сводки месяца/года, графики, 3 темы.
 * Вся логика — в assets/index.html + assets/logic.js (localStorage).
 * Java — WebView и мост: «Поделиться», тосты и автообновление из
 * GitHub Releases (как в Смета PRO): проверка при запуске и по нажатию
 * на версию, скачивание с прогрессом, проверка подписи и versionCode
 * скачанного APK перед установкой.
 */
public class MainActivity extends Activity {
    private WebView webView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        webView = findViewById(R.id.webview);
        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setAllowFileAccess(false);
        ws.setAllowContentAccess(false);
        ws.setBuiltInZoomControls(false);
        ws.setDisplayZoomControls(false);
        ws.setLoadWithOverviewMode(true);
        ws.setUseWideViewPort(true);
        webView.addJavascriptInterface(new JournalBridge(), "Android");
        webView.setWebChromeClient(new WebChromeClient());
        webView.loadUrl("file:///android_asset/index.html");
    }

    @Override
    public void onBackPressed() {
        if (webView == null) { super.onBackPressed(); return; }
        webView.evaluateJavascript("window.handleAndroidBack ? handleAndroidBack() : false",
            new ValueCallback<String>() {
                @Override
                public void onReceiveValue(String value) {
                    if (!"true".equals(value)) {
                        MainActivity.super.onBackPressed();
                    }
                }
            });
    }

    private class JournalBridge {
        @JavascriptInterface
        public void shareText(final String text) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    Intent send = new Intent(Intent.ACTION_SEND);
                    send.setType("text/plain");
                    send.putExtra(Intent.EXTRA_TEXT, text);
                    startActivity(Intent.createChooser(send, "Отправить"));
                }
            });
        }

        @JavascriptInterface
        public void toast(final String msg) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    Toast.makeText(MainActivity.this, msg, Toast.LENGTH_SHORT).show();
                }
            });
        }

        /* ===== Обновления программы из релизов GitHub =====
           Репозиторий: https://github.com/alenjk93-del/WorkJournal
           Новые версии публикуются как GitHub Releases, APK прикладывается
           к релизу файлом WorkJournal-vX.Y.Z.apk; версия определяется по имени.
           Скачанный APK перед установкой проверяется: код версии
           должен быть новее установленного, а подпись — совпадать
           с подписью установленной программы. */
        private static final String UPD_RELEASES_API = "https://api.github.com/repos/alenjk93-del/WorkJournal/releases?per_page=30";
        private static final String UPD_APK_NAME = "WorkJournal-update.apk";

        @JavascriptInterface public String updVersion() {
            try {
                PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
                return "{\"name\":" + JSONObject.quote(pi.versionName) + ",\"code\":" + pi.versionCode + "}";
            } catch (Exception e) { return "{\"name\":\"?\",\"code\":0}"; }
        }

        private String updHttpGet(String urlStr) throws Exception {
            HttpURLConnection c = (HttpURLConnection) new URL(urlStr).openConnection();
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android)");
            c.setRequestProperty("Accept", "application/vnd.github+json");
            c.setConnectTimeout(30000); c.setReadTimeout(30000);
            int code = c.getResponseCode();
            if (code < 200 || code >= 300) throw new Exception("HTTP " + code);
            java.io.InputStream in = c.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream(); byte[] buf = new byte[8192]; int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            in.close();
            return bos.toString("UTF-8");
        }

        private int updCmpVer(String a, String b) {
            String[] pa = a.split("\\."), pb = b.split("\\.");
            int len = Math.max(pa.length, pb.length);
            for (int i = 0; i < len; i++) {
                int va = i < pa.length ? Integer.parseInt(pa[i]) : 0;
                int vb = i < pb.length ? Integer.parseInt(pb[i]) : 0;
                if (va != vb) return va < vb ? -1 : 1;
            }
            return 0;
        }

        private void updJs(final String js) {
            runOnUiThread(new Runnable() { @Override public void run() {
                if (webView != null) webView.evaluateJavascript(js, null);
            }});
        }

        @JavascriptInterface public void updCheck() {
            new Thread(new Runnable() { @Override public void run() {
                String out;
                try {
                    String json = updHttpGet(UPD_RELEASES_API);
                    JSONArray rels = new JSONArray(json);
                    Pattern pat = Pattern.compile("(?i)WorkJournal-v([0-9]+(?:\\.[0-9]+)*)\\.apk");
                    String bestName = null, bestVer = null, bestHref = null; long bestSize = 0;
                    for (int i = 0; i < rels.length(); i++) {
                        JSONObject rel = rels.optJSONObject(i);
                        if (rel == null || rel.optBoolean("draft", false)) continue;
                        JSONArray assets = rel.optJSONArray("assets");
                        if (assets == null) continue;
                        for (int j = 0; j < assets.length(); j++) {
                            JSONObject a = assets.optJSONObject(j);
                            if (a == null) continue;
                            String name = a.optString("name", "");
                            Matcher m = pat.matcher(name);
                            if (!m.find()) continue;
                            String ver = m.group(1);
                            if (bestVer == null || updCmpVer(ver, bestVer) > 0) {
                                bestVer = ver; bestName = name;
                                bestHref = a.optString("browser_download_url", "");
                                bestSize = a.optLong("size", 0);
                            }
                        }
                    }
                    if (bestName == null || bestHref == null || bestHref.length() == 0) {
                        out = "{\"ok\":false,\"error\":\"Нет опубликованных обновлений\"}";
                    } else {
                        out = "{\"ok\":true,\"name\":" + JSONObject.quote(bestName) + ",\"version\":" + JSONObject.quote(bestVer) + ",\"size\":" + bestSize + ",\"href\":" + JSONObject.quote(bestHref) + "}";
                    }
                } catch (Exception e) {
                    out = "{\"ok\":false,\"error\":" + JSONObject.quote("Не удалось проверить обновления: " + e.getMessage()) + "}";
                }
                updJs("window.__updCheckResult && window.__updCheckResult(" + out + ")");
            }}).start();
        }

        @JavascriptInterface public void updDownload(final String href) {
            new Thread(new Runnable() { @Override public void run() {
                File dir = new File(getCacheDir(), "shared"); dir.mkdirs();
                File outFile = new File(dir, UPD_APK_NAME);
                try {
                    String url = href;
                    HttpURLConnection c = null;
                    int code = 0;
                    for (int hop = 0; hop < 6; hop++) {
                        c = (HttpURLConnection) new URL(url).openConnection();
                        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android)");
                        c.setConnectTimeout(30000); c.setReadTimeout(60000);
                        c.setInstanceFollowRedirects(false);
                        code = c.getResponseCode();
                        if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                            String loc = c.getHeaderField("Location");
                            c.disconnect();
                            if (loc == null || loc.length() == 0) throw new Exception("HTTP " + code);
                            url = new URL(new URL(url), loc).toString();
                            continue;
                        }
                        break;
                    }
                    if (code < 200 || code >= 300) throw new Exception("HTTP " + code);
                    long total = c.getContentLengthLong();
                    java.io.InputStream in = c.getInputStream();
                    FileOutputStream fos = new FileOutputStream(outFile);
                    byte[] buf = new byte[32768]; int n; long done = 0;
                    long lastReport = System.currentTimeMillis(), lastBytes = 0;
                    while ((n = in.read(buf)) > 0) {
                        fos.write(buf, 0, n); done += n;
                        long now = System.currentTimeMillis();
                        if (now - lastReport >= 400) {
                            long kbps = (done - lastBytes) * 1000 / Math.max(1, now - lastReport) / 1024;
                            final long d = done, t2 = total, s = kbps;
                            updJs("window.__updProgress && window.__updProgress(" + d + "," + t2 + "," + s + ")");
                            lastReport = now; lastBytes = done;
                        }
                    }
                    fos.close(); in.close();
                    PackageManager pm = getPackageManager();
                    PackageInfo arch = pm.getPackageArchiveInfo(outFile.getAbsolutePath(), PackageManager.GET_SIGNING_CERTIFICATES);
                    if (arch == null) throw new Exception("не удалось прочитать скачанный файл");
                    PackageInfo inst = pm.getPackageInfo(getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
                    if (arch.versionCode <= inst.versionCode) throw new Exception("скачанная версия не новее установленной");
                    String sArch = updSigner(arch), sInst = updSigner(inst);
                    if (sArch == null || sInst == null || !sArch.equals(sInst)) throw new Exception("подпись файла не совпадает с установленной программой");
                    updJs("window.__updDownloadDone && window.__updDownloadDone({\"ok\":true,\"versionName\":" + JSONObject.quote(arch.versionName) + ",\"versionCode\":" + arch.versionCode + "})");
                } catch (Exception e) {
                    try { outFile.delete(); } catch (Exception ignored) {}
                    updJs("window.__updDownloadDone && window.__updDownloadDone({\"ok\":false,\"error\":" + JSONObject.quote(String.valueOf(e.getMessage())) + "})");
                }
            }}).start();
        }

        private String updSigner(PackageInfo pi) {
            try {
                if (android.os.Build.VERSION.SDK_INT >= 28 && pi.signingInfo != null) {
                    Signature[] sigs = pi.signingInfo.getApkContentsSigners();
                    if (sigs != null && sigs.length > 0) return Base64.encodeToString(sigs[0].toByteArray(), Base64.NO_WRAP);
                }
                if (pi.signatures != null && pi.signatures.length > 0) return Base64.encodeToString(pi.signatures[0].toByteArray(), Base64.NO_WRAP);
            } catch (Exception ignored) {}
            return null;
        }

        @JavascriptInterface public void updInstall() {
            runOnUiThread(new Runnable() { @Override public void run() {
                try {
                    Uri uri = Uri.parse("content://com.ngo.workjournal.fileprovider/shared/" + UPD_APK_NAME);
                    Intent it = new Intent(Intent.ACTION_VIEW);
                    it.setDataAndType(uri, "application/vnd.android.package-archive");
                    it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(it);
                } catch (Exception e) { toast("Не удалось начать установку: " + e.getMessage()); }
            }});
        }
    }
}
