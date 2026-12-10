package local.basement;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.webkit.*;
import android.widget.Toast;
import java.io.*;
import java.util.Arrays;

public class MainActivity extends Activity {
    private static final String HOST = "isaac.local";
    private static final int PICK = 1;
    private WebView web;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        web.addJavascriptInterface(new Bridge(), "Android");
        web.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                return serve(r.getUrl().getHost(), r.getUrl().getPath());
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return !HOST.equals(r.getUrl().getHost());
            }
        });
        setContentView(web);
        web.loadUrl("https://" + HOST + "/index.html");
    }

    private WebResourceResponse serve(String host, String path) {
        try {
            if (HOST.equals(host) && path != null && !path.contains("..")) {
                String name = path.substring(1);
                InputStream in = name.equals("game.swf")
                        ? new FileInputStream(game()) : getAssets().open(name);
                String mime = name.endsWith(".html") ? "text/html"
                        : name.endsWith(".js") ? "text/javascript"
                        : name.endsWith(".wasm") ? "application/wasm"
                        : name.endsWith(".swf") ? "application/x-shockwave-flash"
                        : "application/octet-stream";
                return new WebResourceResponse(mime, null, in);
            }
        } catch (IOException ignored) { }
        return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found",
                null, new ByteArrayInputStream(new byte[0]));
    }

    private File game() { return new File(getFilesDir(), "game.swf"); }

    class Bridge {
        @JavascriptInterface public boolean hasGame() { return game().exists(); }
        @JavascriptInterface public void pick() {
            runOnUiThread(() -> {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                startActivityForResult(i, PICK);
            });
        }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != PICK || res != RESULT_OK || data == null) return;
        new Thread(() -> {
            try {
                importGame(data);
                runOnUiThread(() -> web.reload());
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this,
                        "Не получилось: " + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    private void importGame(Intent data) throws IOException {
        File tmp = new File(getCacheDir(), "import.bin");
        try (InputStream in = getContentResolver().openInputStream(data.getData());
             OutputStream out = new FileOutputStream(tmp)) {
            if (in == null) throw new IOException("не удалось открыть файл");
            copy(in, out, Long.MAX_VALUE);
        }
        File part = new File(getFilesDir(), "game.part");
        try (RandomAccessFile f = new RandomAccessFile(tmp, "r")) {
            long start = 0, len = f.length();
            if (len < 8) throw new IOException("файл слишком мал");
            if (!isSwf(f, 0)) {
                f.seek(len - 8);
                int magic = Integer.reverseBytes(f.readInt());
                long size = Integer.reverseBytes(f.readInt()) & 0xffffffffL;
                if (magic != 0xFA123456 || size < 8 || size > len - 8)
                    throw new IOException("это не SWF и не Flash-projector EXE");
                start = len - 8 - size;
                len = size;
                if (!isSwf(f, start)) throw new IOException("SWF внутри EXE не найден");
            }
            f.seek(start);
            try (OutputStream out = new FileOutputStream(part);
                 InputStream in = new FileInputStream(f.getFD())) {
                copy(in, out, len);
            }
        } finally { tmp.delete(); }
        if (!part.renameTo(game())) throw new IOException("не удалось сохранить");
    }

    private static boolean isSwf(RandomAccessFile f, long pos) throws IOException {
        byte[] h = new byte[3];
        f.seek(pos);
        f.readFully(h);
        return (h[0] == 'F' || h[0] == 'C' || h[0] == 'Z') &&
                Arrays.equals(new byte[]{h[1], h[2]}, new byte[]{'W', 'S'});
    }

    private static void copy(InputStream in, OutputStream out, long left) throws IOException {
        byte[] b = new byte[65536];
        int n;
        while (left > 0 && (n = in.read(b, 0, (int) Math.min(b.length, left))) > 0) {
            out.write(b, 0, n);
            left -= n;
        }
    }

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }
    @Override protected void onPause() {
        web.evaluateJavascript("releaseAll()", null);
        web.onPause();
        super.onPause();
    }
    @Override protected void onResume() { super.onResume(); web.onResume(); }
}
