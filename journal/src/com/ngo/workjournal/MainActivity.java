package com.ngo.workjournal;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.database.Cursor;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.os.Bundle;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Журнал работ 1.3.0 — учёт рабочего времени и заработка:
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
    private static final int REQ_CREATE_DOC = 1001;
    private static final int REQ_OPEN_TREE = 1002;
    private static final int REQ_OPEN_DOC = 1003;
    private byte[] pendingSaveBytes;
    private String pendingSaveName;
    private String pendingJournalText;
    private String pendingJournalName;
    private boolean pageLoaded;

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
        webView.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                pageLoaded = true;
                deliverJournalToWebView();
            }
        });
        captureJournalIntent(getIntent());
        webView.loadUrl("file:///android_asset/index.html");
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        captureJournalIntent(intent);
        deliverJournalToWebView();
    }

    // Файл .wj, открытый тапом в проводнике или через «Поделиться»:
    // читаем только этот URI, текст отдаём в JS, где он проверяется
    // как журнал и добавляется в каталог журналов (свой журнал не
    // трогается). Не-журнал отклоняется тостом.
    private void captureJournalIntent(Intent intent) {
        try {
            if (intent == null) return;
            Uri data = intent.getData();
            if (data == null && Intent.ACTION_SEND.equals(intent.getAction())) {
                android.os.Parcelable extra = intent.getParcelableExtra(Intent.EXTRA_STREAM);
                if (extra instanceof Uri) data = (Uri) extra;
            }
            if (data == null) return;
            if (!Intent.ACTION_VIEW.equals(intent.getAction()) && !Intent.ACTION_SEND.equals(intent.getAction())) return;
            java.io.InputStream in = null;
            try {
                try {
                    if ("file".equals(data.getScheme())) in = new java.io.FileInputStream(new File(data.getPath()));
                    else in = getContentResolver().openInputStream(data);
                } catch (Exception e) {
                    try { in = getContentResolver().openInputStream(data); } catch (Exception ignored) {}
                }
                if (in == null) {
                    Toast.makeText(this, "Не удалось прочитать файл журнала", Toast.LENGTH_LONG).show();
                    return;
                }
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[8192]; int n;
                while ((n = in.read(buf)) > 0) { bos.write(buf, 0, n); if (bos.size() > 5000000) break; }
                String text = bos.toString("UTF-8");
                if (text != null && text.length() > 0 && text.length() < 5000000) {
                    pendingJournalText = text;
                    String nm = null;
                    try { nm = docDisplayName(data); } catch (Exception ignored) {}
                    if (nm == null || nm.isEmpty()) nm = data.getLastPathSegment();
                    pendingJournalName = nm == null ? "Журнал.wj" : nm;
                } else Toast.makeText(this, "Файл журнала пустой или слишком большой", Toast.LENGTH_LONG).show();
            } finally {
                if (in != null) try { in.close(); } catch (Exception ignored) {}
            }
        } catch (Exception e) {
            try { Toast.makeText(this, "Не удалось прочитать файл журнала", Toast.LENGTH_LONG).show(); } catch (Exception ignored) {}
        }
    }
    private void deliverJournalToWebView() {
        if (!pageLoaded || pendingJournalText == null || webView == null) return;
        final String js = "window.__fileOpened && window.__fileOpened(" + JSONObject.quote(pendingJournalText) + "," + JSONObject.quote(pendingJournalName == null ? "" : pendingJournalName) + ")";
        pendingJournalText = null; pendingJournalName = null;
        runOnUiThread(new Runnable() { @Override public void run() { if (webView != null) webView.evaluateJavascript(js, null); } });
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


    /* ===== Папка каталога на телефоне (1.3.0), как «Папка смет» в Смета PRO =====
       Два пути: папка «Журнал работ» в корне памяти через File API
       (нужен доступ ко всем файлам, Android 11+) и любая папка через
       SAF (ACTION_OPEN_DOCUMENT_TREE, разрешение запоминается навсегда).
       Экспорт с выбором места — ACTION_CREATE_DOCUMENT, импорт из файла —
       ACTION_OPEN_DOCUMENT. */
    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_CREATE_DOC && resultCode == RESULT_OK && data != null && data.getData() != null && pendingSaveBytes != null) {
            try {
                OutputStream os = getContentResolver().openOutputStream(data.getData());
                os.write(pendingSaveBytes); os.close();
                Toast.makeText(this, "Сохранено: " + pendingSaveName, Toast.LENGTH_LONG).show();
            } catch (Exception e) {
                Toast.makeText(this, "Не удалось сохранить файл: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
            pendingSaveBytes = null; pendingSaveName = null;
        }
        if (requestCode == REQ_OPEN_TREE && resultCode == RESULT_OK && data != null && data.getData() != null) {
            try {
                Uri treeUri = data.getData();
                int flags = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
                getContentResolver().takePersistableUriPermission(treeUri, flags);
                getSharedPreferences("journal_folder", MODE_PRIVATE).edit().putString("tree_uri", treeUri.toString()).remove("folder_backend").remove("folder_path").apply();
                runOnUiThread(new Runnable() { @Override public void run() { if (webView != null) webView.evaluateJavascript("window.__folderPicked && window.__folderPicked(true)", null); } });
                Toast.makeText(this, "Папка каталога выбрана", Toast.LENGTH_LONG).show();
            } catch (Exception e) {
                Toast.makeText(this, "Не удалось сохранить доступ к папке: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == REQ_OPEN_TREE) {
            runOnUiThread(new Runnable() { @Override public void run() { if (webView != null) webView.evaluateJavascript("window.__folderPicked && window.__folderPicked(false)", null); } });
        }
        if (requestCode == REQ_OPEN_DOC) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                try {
                    String text = readDocText(data.getData());
                    String name = docDisplayName(data.getData());
                    final String js = "window.__fileOpened && window.__fileOpened(" + JSONObject.quote(text) + "," + JSONObject.quote(name) + ")";
                    runOnUiThread(new Runnable() { @Override public void run() { if (webView != null) webView.evaluateJavascript(js, null); } });
                } catch (Exception e) {
                    Toast.makeText(this, "Не удалось прочитать файл: " + e.getMessage(), Toast.LENGTH_LONG).show();
                }
            }
        }
    }

    private boolean isFileBackend() {
        return "file".equals(getSharedPreferences("journal_folder", MODE_PRIVATE).getString("folder_backend", ""));
    }
    private File getFileFolder() {
        String path = getSharedPreferences("journal_folder", MODE_PRIVATE).getString("folder_path", "");
        return path.isEmpty() ? null : new File(path);
    }
    private File fileForPath(String relPath) throws Exception {
        File base = getFileFolder(); if (base == null) throw new Exception("Папка не выбрана");
        File f = relPath == null || relPath.isEmpty() ? base : new File(base, relPath);
        String canonBase = base.getCanonicalPath(), canonF = f.getCanonicalPath();
        if (!canonF.equals(canonBase) && !canonF.startsWith(canonBase + File.separator)) throw new Exception("Недопустимый путь");
        return f;
    }
    private boolean tryCreateFileFolder() {
        try {
            File root = Environment.getExternalStorageDirectory();
            File dir = new File(root, "Журнал работ");
            if (!dir.exists() && !dir.mkdirs() && !dir.exists()) return false;
            getSharedPreferences("journal_folder", MODE_PRIVATE).edit().putString("folder_backend", "file").putString("folder_path", dir.getAbsolutePath()).remove("pending_auto_create").remove("tree_uri").apply();
            return true;
        } catch (Exception e) { return false; }
    }
    private boolean hasAllFilesAccess() {
        try { return android.os.Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager(); } catch (Exception e) { return false; }
    }
    @Override protected void onResume() {
        super.onResume();
        boolean pending = getSharedPreferences("journal_folder", MODE_PRIVATE).getBoolean("pending_auto_create", false);
        if (pending && hasAllFilesAccess()) {
            if (tryCreateFileFolder()) {
                runOnUiThread(new Runnable() { @Override public void run() { if (webView != null) webView.evaluateJavascript("window.__folderAutoCreated && window.__folderAutoCreated()", null); } });
                Toast.makeText(this, "Папка «Журнал работ» создана в корне", Toast.LENGTH_LONG).show();
            }
        }
    }
    private String okJson(boolean ok, String err) {
        try { JSONObject o = new JSONObject(); o.put("ok", ok); if (!ok) o.put("error", err == null ? "" : err); return o.toString(); } catch (Exception e) { return "{\"ok\":false}"; }
    }
    private String mimeForName(String name) {
        if (name.endsWith(".wj")) return "application/vnd.workjournal";
        if (name.endsWith(".json")) return "application/json";
        if (name.endsWith(".txt")) return "text/plain";
        return "application/octet-stream";
    }
    private String fileListJson(String relPath) {
        try {
            File dir = fileForPath(relPath);
            File[] files = dir.listFiles();
            JSONArray arr = new JSONArray();
            if (files != null) for (File f : files) {
                JSONObject e = new JSONObject(); e.put("name", f.getName()); e.put("dir", f.isDirectory()); e.put("mime", f.isDirectory() ? "vnd.android.document/directory" : mimeForName(f.getName())); e.put("size", f.isDirectory() ? 0 : f.length()); e.put("modified", f.lastModified());
                if (f.isDirectory()) {
                    int dc = 0, fc = 0; File[] kids = f.listFiles(); if (kids != null) for (File k : kids) { if (k.isDirectory()) dc++; else fc++; }
                    e.put("dirs", dc); e.put("files", fc);
                }
                arr.put(e);
            }
            JSONObject out = new JSONObject(); out.put("ok", true); out.put("path", relPath == null ? "" : relPath); out.put("rootName", "Журнал работ"); out.put("entries", arr); return out.toString();
        } catch (Exception e) { return okJson(false, e.getMessage()); }
    }
    private void deleteFileRecursive(File f) throws Exception {
        if (f.isDirectory()) { File[] kids = f.listFiles(); if (kids != null) for (File k : kids) deleteFileRecursive(k); }
        if (!f.delete()) throw new Exception("Не удалось удалить: " + f.getName());
    }
    private Uri getTreeUri() {
        String s = getSharedPreferences("journal_folder", MODE_PRIVATE).getString("tree_uri", null);
        return s == null ? null : Uri.parse(s);
    }
    private Uri findChildDoc(Uri parentDoc, String name) throws Exception {
        Uri tree = getTreeUri();
        Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(parentDoc));
        Cursor c = getContentResolver().query(childrenUri, new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null);
        try {
            if (c != null) while (c.moveToNext()) {
                if (name.equals(c.getString(1))) return DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0));
            }
        } finally { if (c != null) c.close(); }
        return null;
    }
    private Uri docForPath(String relPath) throws Exception {
        Uri tree = getTreeUri(); if (tree == null) throw new Exception("Папка не выбрана");
        Uri doc = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
        if (relPath == null || relPath.isEmpty() || relPath.equals("/")) return doc;
        for (String part : relPath.split("/")) {
            if (part.isEmpty()) continue;
            Uri next = findChildDoc(doc, part);
            if (next == null) throw new Exception("Папка не найдена: " + part);
            doc = next;
        }
        return doc;
    }
    private String docDisplayName(Uri doc) {
        Cursor c = null;
        try {
            c = getContentResolver().query(doc, new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null);
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Exception ignored) {} finally { if (c != null) c.close(); }
        return "";
    }
    private String docMime(Uri doc) {
        Cursor c = null;
        try {
            c = getContentResolver().query(doc, new String[]{DocumentsContract.Document.COLUMN_MIME_TYPE}, null, null, null);
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Exception ignored) {} finally { if (c != null) c.close(); }
        return "application/octet-stream";
    }
    private String readDocText(Uri doc) throws Exception {
        java.io.InputStream in = getContentResolver().openInputStream(doc);
        if (in == null) throw new Exception("нет доступа к файлу");
        ByteArrayOutputStream bos = new ByteArrayOutputStream(); byte[] buf = new byte[8192]; int n;
        while ((n = in.read(buf)) > 0) { bos.write(buf, 0, n); if (bos.size() > 5000000) { in.close(); throw new Exception("файл слишком большой"); } }
        in.close();
        return bos.toString("UTF-8");
    }
    private String folderListJson(String relPath) {
        try {
            Uri doc = docForPath(relPath);
            Uri tree = getTreeUri();
            Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(doc));
            Cursor c = getContentResolver().query(childrenUri, new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED}, null, null, null);
            JSONArray arr = new JSONArray();
            try {
                if (c != null) while (c.moveToNext()) {
                    JSONObject e = new JSONObject();
                    String docId = c.getString(0);
                    e.put("name", c.getString(1));
                    String mime = c.getString(2);
                    boolean isDir = "vnd.android.document/directory".equals(mime);
                    e.put("dir", isDir);
                    e.put("mime", mime == null ? "" : mime);
                    e.put("size", c.isNull(3) ? 0 : c.getLong(3));
                    e.put("modified", c.isNull(4) ? 0 : c.getLong(4));
                    if (isDir) {
                        int dc = 0, fc = 0;
                        try {
                            Uri subDoc = DocumentsContract.buildDocumentUriUsingTree(tree, docId);
                            Uri subChildren = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(subDoc));
                            Cursor sc = getContentResolver().query(subChildren, new String[]{DocumentsContract.Document.COLUMN_MIME_TYPE}, null, null, null);
                            try { if (sc != null) while (sc.moveToNext()) { if ("vnd.android.document/directory".equals(sc.getString(0))) dc++; else fc++; } } finally { if (sc != null) sc.close(); }
                        } catch (Exception ignored) {}
                        e.put("dirs", dc); e.put("files", fc);
                    }
                    arr.put(e);
                }
            } finally { if (c != null) c.close(); }
            JSONObject out = new JSONObject(); out.put("ok", true); out.put("path", relPath == null ? "" : relPath); out.put("rootName", docDisplayName(docForPath(""))); out.put("entries", arr);
            return out.toString();
        } catch (Exception e) { return okJson(false, e.getMessage()); }
    }
    private Uri writeSafFile(Uri parentDoc, String fileName, String mime, byte[] bytes) throws Exception {
        Uri existing = findChildDoc(parentDoc, fileName);
        if (existing != null) DocumentsContract.deleteDocument(getContentResolver(), existing);
        Uri newDoc = DocumentsContract.createDocument(getContentResolver(), parentDoc, mime == null || mime.isEmpty() ? "application/octet-stream" : mime, fileName);
        if (newDoc == null) throw new Exception("Не удалось создать файл");
        OutputStream os = getContentResolver().openOutputStream(newDoc); os.write(bytes); os.close();
        return newDoc;
    }
    private void deleteSafDoc(Uri doc) throws Exception {
        String mime = docMime(doc);
        if ("vnd.android.document/directory".equals(mime)) {
            Uri tree = getTreeUri();
            Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(doc));
            Cursor c = getContentResolver().query(childrenUri, new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID}, null, null, null);
            List<Uri> kids = new ArrayList<>();
            try { if (c != null) while (c.moveToNext()) kids.add(DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))); } finally { if (c != null) c.close(); }
            for (Uri kid : kids) deleteSafDoc(kid);
        }
        DocumentsContract.deleteDocument(getContentResolver(), doc);
    }
    private void launchCreateDocument(final String name, final String mime, final byte[] bytes) {
        runOnUiThread(new Runnable() { @Override public void run() {
            pendingSaveBytes = bytes; pendingSaveName = name;
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType(mime);
            i.putExtra(Intent.EXTRA_TITLE, name);
            try { startActivityForResult(i, REQ_CREATE_DOC); }
            catch (Exception e) { Toast.makeText(MainActivity.this, "Не удалось открыть выбор места: " + e.getMessage(), Toast.LENGTH_LONG).show(); }
        }});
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

        /* ===== Папка каталога и файлы (1.3.0) ===== */
        @JavascriptInterface public String folderAutoCreate() {
            try {
                if (hasAllFilesAccess()) {
                    boolean ok = tryCreateFileFolder();
                    JSONObject o = new JSONObject(); o.put("ok", ok); if (!ok) o.put("error", "Не удалось создать папку в корне"); return o.toString();
                } else {
                    getSharedPreferences("journal_folder", MODE_PRIVATE).edit().putBoolean("pending_auto_create", true).apply();
                    runOnUiThread(new Runnable() { @Override public void run() {
                        try {
                            Intent i;
                            if (android.os.Build.VERSION.SDK_INT >= 30) { i = new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION); i.setData(Uri.parse("package:" + getPackageName())); }
                            else { i = new Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION); }
                            startActivity(i);
                        } catch (Exception e) { Toast.makeText(MainActivity.this, "Откройте Настройки > Доступ ко всем файлам и разрешите для Журнала работ", Toast.LENGTH_LONG).show(); }
                    }});
                    JSONObject o = new JSONObject(); o.put("ok", false); o.put("needsPermission", true); return o.toString();
                }
            } catch (Exception e) { return okJson(false, e.getMessage()); }
        }
        @JavascriptInterface public String folderStatus() {
            try {
                if (isFileBackend()) {
                    File f = getFileFolder();
                    JSONObject o = new JSONObject(); o.put("configured", f != null && f.exists()); o.put("rootName", "Журнал работ"); o.put("backend", "file"); return o.toString();
                }
                Uri tree = getTreeUri();
                JSONObject o = new JSONObject();
                if (tree == null) { o.put("configured", false); return o.toString(); }
                o.put("configured", true); o.put("rootName", docDisplayName(docForPath(""))); o.put("backend", "saf"); return o.toString();
            } catch (Exception e) { try { JSONObject o = new JSONObject(); o.put("configured", false); o.put("error", String.valueOf(e.getMessage())); return o.toString(); } catch (Exception ignored) { return "{\"configured\":false}"; } }
        }
        @JavascriptInterface public void folderPick() {
            runOnUiThread(new Runnable() { @Override public void run() {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
                try { startActivityForResult(i, REQ_OPEN_TREE); } catch (Exception e) { Toast.makeText(MainActivity.this, "Не удалось открыть выбор папки: " + e.getMessage(), Toast.LENGTH_LONG).show(); }
            }});
        }
        @JavascriptInterface public String folderList(String relPath) { if (isFileBackend()) return fileListJson(relPath == null ? "" : relPath); return folderListJson(relPath == null ? "" : relPath); }
        @JavascriptInterface public String folderCreate(String relPath, String name) {
            if (isFileBackend()) { try { File d = new File(fileForPath(relPath == null ? "" : relPath), name); boolean ok = d.exists() || d.mkdirs(); return okJson(ok, ok ? null : "Не удалось создать папку"); } catch (Exception e) { return okJson(false, e.getMessage()); } }
            try { Uri parent = docForPath(relPath == null ? "" : relPath); Uri d = DocumentsContract.createDocument(getContentResolver(), parent, "vnd.android.document/directory", name); return okJson(d != null, d == null ? "Не удалось создать папку" : null); } catch (Exception e) { return okJson(false, e.getMessage()); }
        }
        @JavascriptInterface public String folderDelete(String relPath, String name) {
            if (isFileBackend()) { try { deleteFileRecursive(new File(fileForPath(relPath == null ? "" : relPath), name)); return okJson(true, null); } catch (Exception e) { return okJson(false, e.getMessage()); } }
            try { Uri parent = docForPath(relPath == null ? "" : relPath); Uri doc = findChildDoc(parent, name); if (doc == null) return okJson(false, "Не найдено"); deleteSafDoc(doc); return okJson(true, null); } catch (Exception e) { return okJson(false, e.getMessage()); }
        }
        @JavascriptInterface public String folderSaveText(String relPath, String fileName, String text) {
            if (isFileBackend()) { try { File f = new File(fileForPath(relPath == null ? "" : relPath), fileName); FileOutputStream fos = new FileOutputStream(f); fos.write(text.getBytes("UTF-8")); fos.close(); return okJson(true, null); } catch (Exception e) { return okJson(false, e.getMessage()); } }
            try { Uri parent = docForPath(relPath == null ? "" : relPath); writeSafFile(parent, fileName, mimeForName(fileName), text.getBytes("UTF-8")); return okJson(true, null); } catch (Exception e) { return okJson(false, e.getMessage()); }
        }
        @JavascriptInterface public String folderReadText(String relPath, String name) {
            try {
                String text;
                if (isFileBackend()) {
                    File f = new File(fileForPath(relPath == null ? "" : relPath), name);
                    byte[] bytes = java.nio.file.Files.readAllBytes(f.toPath());
                    if (bytes.length > 5000000) throw new Exception("файл слишком большой");
                    text = new String(bytes, "UTF-8");
                } else {
                    Uri parent = docForPath(relPath == null ? "" : relPath); Uri doc = findChildDoc(parent, name); if (doc == null) return okJson(false, "Файл не найден");
                    text = readDocText(doc);
                }
                JSONObject o = new JSONObject(); o.put("ok", true); o.put("text", text); o.put("name", name); return o.toString();
            } catch (Exception e) { return okJson(false, e.getMessage()); }
        }
        @JavascriptInterface public void folderShare(String relPath, final String name) {
            runOnUiThread(new Runnable() { @Override public void run() {
                try {
                    if (isFileBackend()) {
                        File f = new File(fileForPath(relPath == null ? "" : relPath), name);
                        File dir = new File(getCacheDir(), "shared"); dir.mkdirs();
                        String safe = name.replace('/', '_').replace('\\', '_');
                        File cf = new File(dir, safe);
                        java.io.InputStream in = new java.io.FileInputStream(f); FileOutputStream out = new FileOutputStream(cf);
                        byte[] buf = new byte[8192]; int n; while ((n = in.read(buf)) > 0) out.write(buf, 0, n); in.close(); out.close();
                        Uri uri = Uri.parse("content://com.ngo.workjournal.fileprovider/shared/" + safe);
                        Intent i = new Intent(Intent.ACTION_SEND); i.setType(mimeForName(name)); i.putExtra(Intent.EXTRA_STREAM, uri); i.putExtra(Intent.EXTRA_SUBJECT, safe); i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(Intent.createChooser(i, "Отправить файл"));
                    } else {
                        Uri parent = docForPath(relPath == null ? "" : relPath); Uri doc = findChildDoc(parent, name); if (doc == null) { Toast.makeText(MainActivity.this, "Файл не найден", Toast.LENGTH_LONG).show(); return; }
                        Intent i = new Intent(Intent.ACTION_SEND); i.setType(mimeForName(name)); i.putExtra(Intent.EXTRA_STREAM, doc); i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(Intent.createChooser(i, "Отправить файл"));
                    }
                } catch (Exception e) { Toast.makeText(MainActivity.this, "Не удалось отправить файл: " + e.getMessage(), Toast.LENGTH_LONG).show(); }
            }});
        }
        @JavascriptInterface public void saveTextFile(String name, String text) { try { launchCreateDocument(name, mimeForName(name), text.getBytes("UTF-8")); } catch (Exception e) { toast("Не удалось сохранить: " + e.getMessage()); } }
        @JavascriptInterface public void openTextFile() {
            runOnUiThread(new Runnable() { @Override public void run() {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                try { startActivityForResult(i, REQ_OPEN_DOC); } catch (Exception e) { Toast.makeText(MainActivity.this, "Не удалось открыть выбор файла: " + e.getMessage(), Toast.LENGTH_LONG).show(); }
            }});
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
