package com.fayda.idprinter;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintManager;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.UUID;

public class MainActivity extends AppCompatActivity {

    private static final int STORAGE_PERMISSION_CODE = 1001;
    private static final String PREFS_NAME = "FaydaLicensePrefs";
    private static final String KEY_ACTIVATED = "activated_key";
    // ሚስጥራዊ ቃል (key_generator.html ውስጥ ካለው ጋር አንድ ዓይነት መሆን አለበት)
    private static final String SECRET_SALT = "MICAH_FAYDA_2026#KEY";

    private WebView webView;
    private ValueCallback<Uri[]> filePathCallback;

    private String pendingBase64 = null;
    private String pendingFileName = null;

    private final ActivityResultLauncher<Intent> fileChooserLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (filePathCallback == null) return;

                Uri[] results = null;
                if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
                    Intent data = result.getData();
                    if (data.getData() != null) {
                        results = new Uri[]{data.getData()};
                    } else if (data.getClipData() != null) {
                        int count = data.getClipData().getItemCount();
                        results = new Uri[count];
                        for (int i = 0; i < count; i++) {
                            results[i] = data.getClipData().getItemAt(i).getUri();
                        }
                    }
                }
                filePathCallback.onReceiveValue(results);
                filePathCallback = null;
            });

    @SuppressLint({"SetJavaScriptEnabled", "JavascriptInterface"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        webView = new WebView(this);
        setContentView(webView);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(true);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                String scheme = uri.getScheme();
                if ("tg".equalsIgnoreCase(scheme)
                        || "https".equalsIgnoreCase(scheme)
                        || "http".equalsIgnoreCase(scheme)) {
                    openExternalUrl(uri.toString(), "https://t.me/micah_t");
                    return true;
                }
                return false;
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                             FileChooserParams fileChooserParams) {
                if (filePathCallback != null) {
                    filePathCallback.onReceiveValue(null);
                }
                filePathCallback = callback;

                Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("image/*");

                try {
                    fileChooserLauncher.launch(Intent.createChooser(intent, "ፎቶ ይምረጡ / Select Photo"));
                } catch (Exception e) {
                    filePathCallback.onReceiveValue(null);
                    filePathCallback = null;
                    showToast("ፎቶ መምረጫ መክፈት አልተቻለም");
                    return false;
                }
                return true;
            }
        });

        webView.addJavascriptInterface(new AndroidBridge(), "AndroidBridge");
        webView.loadUrl("file:///android_asset/index.html");

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (webView != null && webView.canGoBack()) {
                    webView.goBack();
                } else {
                    setEnabled(false);
                    getOnBackPressedDispatcher().onBackPressed();
                }
            }
        });
    }

    private String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : hash) {
                sb.append(String.format(Locale.US, "%02X", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private String getDeviceCode() {
        String androidId = Settings.Secure.getString(getContentResolver(), Settings.Secure.ANDROID_ID);
        if (androidId == null || androidId.trim().isEmpty()) {
            SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
            androidId = prefs.getString("fallback_id", null);
            if (androidId == null) {
                androidId = UUID.randomUUID().toString();
                prefs.edit().putString("fallback_id", androidId).apply();
            }
        }
        String hash = sha256Hex("FAYDA_DEV:" + androidId.trim());
        String raw = hash.substring(0, 12);
        return raw.substring(0, 4) + "-" + raw.substring(4, 8) + "-" + raw.substring(8, 12);
    }

    private String computeExpectedKeyClean(String deviceCode) {
        String clean = deviceCode.replaceAll("[^A-Za-z0-9]", "").toUpperCase(Locale.US);
        String hash = sha256Hex(clean + ":" + SECRET_SALT);
        return hash.length() >= 12 ? hash.substring(0, 12) : "";
    }

    private boolean isDeviceActivated() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        String saved = prefs.getString(KEY_ACTIVATED, "");
        if (saved == null || saved.isEmpty()) return false;
        String expected = computeExpectedKeyClean(getDeviceCode());
        return !expected.isEmpty() && expected.equals(saved);
    }

    private boolean verifyAndSaveKey(String inputKey) {
        if (inputKey == null) return false;
        String cleanInput = inputKey.replaceAll("[^A-Za-z0-9]", "").toUpperCase(Locale.US);
        String expected = computeExpectedKeyClean(getDeviceCode());
        if (!expected.isEmpty() && expected.equals(cleanInput)) {
            SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
            prefs.edit().putString(KEY_ACTIVATED, cleanInput).apply();
            return true;
        }
        return false;
    }

    private void showToast(String message) {
        runOnUiThread(() -> Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show());
    }

    private void copyToClipboard(String text) {
        runOnUiThread(() -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("DeviceCode", text));
                showToast("ኮፒ ተደርጓል፦ " + text);
            }
        });
    }

    private void openExternalUrl(String primaryUrl, String fallbackUrl) {
        runOnUiThread(() -> {
            try {
                Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(primaryUrl));
                startActivity(intent);
            } catch (Exception e) {
                try {
                    Intent fallback = new Intent(Intent.ACTION_VIEW, Uri.parse(fallbackUrl));
                    startActivity(fallback);
                } catch (Exception ex) {
                    showToast("ቴሌግራም መክፈት አልተቻለም");
                }
            }
        });
    }

    private void savePngToDownloads(String base64Data, String fileName) {
        if (!isDeviceActivated()) {
            showToast("እባክዎ መጀመሪያ አፑን ያስከፍቱ");
            return;
        }
        try {
            String cleanBase64 = base64Data;
            if (cleanBase64.contains(",")) {
                cleanBase64 = cleanBase64.substring(cleanBase64.indexOf(",") + 1);
            }
            byte[] imageBytes = Base64.decode(cleanBase64, Base64.DEFAULT);

            if (fileName == null || fileName.trim().isEmpty()) {
                fileName = "Fayda_ID_" + System.currentTimeMillis() + ".png";
            }
            if (!fileName.toLowerCase().endsWith(".png")) {
                fileName = fileName + ".png";
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentResolver resolver = getContentResolver();
                ContentValues values = new ContentValues();
                values.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
                values.put(MediaStore.MediaColumns.MIME_TYPE, "image/png");
                values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                values.put(MediaStore.MediaColumns.IS_PENDING, 1);

                Uri uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (uri == null) {
                    showToast("ፋይሉን ማስቀመጥ አልተቻለም");
                    return;
                }

                try (OutputStream out = resolver.openOutputStream(uri)) {
                    if (out != null) {
                        out.write(imageBytes);
                        out.flush();
                    }
                }

                values.clear();
                values.put(MediaStore.MediaColumns.IS_PENDING, 0);
                resolver.update(uri, values, null, null);

                showToast("በDownloads ውስጥ ተቀምጧል፦ " + fileName);
            } else {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        != PackageManager.PERMISSION_GRANTED) {
                    pendingBase64 = base64Data;
                    pendingFileName = fileName;
                    ActivityCompat.requestPermissions(
                            this,
                            new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE},
                            STORAGE_PERMISSION_CODE
                    );
                    return;
                }

                File downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                if (!downloadsDir.exists()) {
                    downloadsDir.mkdirs();
                }
                File outFile = new File(downloadsDir, fileName);
                try (FileOutputStream fos = new FileOutputStream(outFile)) {
                    fos.write(imageBytes);
                    fos.flush();
                }
                MediaScannerConnection.scanFile(this, new String[]{outFile.getAbsolutePath()},
                        new String[]{"image/png"}, null);

                showToast("በDownloads ውስጥ ተቀምጧል፦ " + fileName);
            }
        } catch (Exception e) {
            showToast("ስህተት ተፈጥሯል፦ " + e.getMessage());
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == STORAGE_PERMISSION_CODE) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                if (pendingBase64 != null) {
                    String b64 = pendingBase64;
                    String name = pendingFileName;
                    pendingBase64 = null;
                    pendingFileName = null;
                    savePngToDownloads(b64, name);
                }
            } else {
                showToast("ፋይል ለማስቀመጥ የማከማቻ ፈቃድ ያስፈልጋል");
            }
        }
    }

    public class AndroidBridge {

        @JavascriptInterface
        public String getDeviceCode() {
            return MainActivity.this.getDeviceCode();
        }

        @JavascriptInterface
        public boolean isActivated() {
            return MainActivity.this.isDeviceActivated();
        }

        @JavascriptInterface
        public boolean verifyKey(String inputKey) {
            return MainActivity.this.verifyAndSaveKey(inputKey);
        }

        @JavascriptInterface
        public void copyText(String text) {
            MainActivity.this.copyToClipboard(text);
        }

        @JavascriptInterface
        public void sendCodeToTelegram(String code) {
            MainActivity.this.copyToClipboard(code);
            String msg = Uri.encode("ሰላም Micah፣ የ Fayda ID Studio ማስከፈቻ ቁልፍ እፈልጋለሁ።\nDevice Code: " + code);
            openExternalUrl("https://t.me/micah_t?text=" + msg, "tg://resolve?domain=micah_t");
        }

        @JavascriptInterface
        public void savePng(String base64Data, String fileName) {
            savePngToDownloads(base64Data, fileName);
        }

        @JavascriptInterface
        public void printPage(String jobName) {
            if (!isDeviceActivated()) {
                showToast("እባክዎ መጀመሪያ አፑን ያስከፍቱ");
                return;
            }
            runOnUiThread(() -> {
                try {
                    PrintManager printManager = (PrintManager) getSystemService(Context.PRINT_SERVICE);
                    if (printManager == null) {
                        showToast("Print አገልግሎት አልተገኘም");
                        return;
                    }
                    String name = (jobName == null || jobName.trim().isEmpty())
                            ? "Fayda_ID_Card" : jobName;
                    PrintDocumentAdapter adapter = webView.createPrintDocumentAdapter(name);
                    PrintAttributes attributes = new PrintAttributes.Builder()
                            .setColorMode(PrintAttributes.COLOR_MODE_COLOR)
                            .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                            .build();
                    printManager.print(name, adapter, attributes);
                } catch (Exception e) {
                    showToast("Print ማድረግ አልተቻለም፦ " + e.getMessage());
                }
            });
        }

        @JavascriptInterface
        public void openTelegram(String username) {
            String clean = (username == null || username.trim().isEmpty())
                    ? "micah_t"
                    : username.replace("@", "").trim();
            openExternalUrl("tg://resolve?domain=" + clean, "https://t.me/" + clean);
        }

        @JavascriptInterface
        public void toast(String message) {
            showToast(message);
        }
    }
}
