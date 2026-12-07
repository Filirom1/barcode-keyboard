package com.filirom1.barcodekeyboard;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.util.Log;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.journeyapps.barcodescanner.ScanContract;
import com.journeyapps.barcodescanner.ScanIntentResult;
import com.journeyapps.barcodescanner.ScanOptions;

public final class MainActivity extends AppCompatActivity {
    private static final String TAG = "BarcodeKeyboard";
    private static final String SCANNER_SCHEME = "barcodekeyboard";
    private static final int BACKGROUND = Color.rgb(11, 18, 32);
    private static final int FOREGROUND = Color.rgb(241, 245, 249);
    private static final int MUTED = Color.rgb(148, 163, 184);
    private static final int ACCENT = Color.rgb(59, 130, 246);

    private EditText receiverInput;
    private ActivityResultLauncher<ScanOptions> qrScanner;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        qrScanner = registerForActivityResult(new ScanContract(), this::onQrScanned);
        debugLog(Log.INFO, "MainActivity created: " + describeUri(getIntent().getData()));
        if (openAppLink(getIntent())) {
            finish();
            return;
        }

        setContentView(createContent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (openAppLink(intent)) finish();
    }

    private boolean openAppLink(Intent intent) {
        if (!Intent.ACTION_VIEW.equals(intent.getAction()) || intent.getData() == null) {
            return false;
        }
        try {
            debugLog(Log.INFO, "Opening App Link: " + describeUri(intent.getData()));
            launchScanner(toLocalScannerUri(intent.getData().toString()));
            return true;
        } catch (IllegalArgumentException error) {
            debugLog(Log.ERROR, "Could not process App Link", error);
            Toast.makeText(this, error.getMessage(), Toast.LENGTH_LONG).show();
            return false;
        }
    }

    private ScrollView createContent() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BACKGROUND);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER_VERTICAL);
        content.setPadding(dp(28), dp(36), dp(28), dp(36));
        scroll.addView(content, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        TextView title = text(getString(R.string.app_name), 30, FOREGROUND, true);
        content.addView(title, matchWrap());

        TextView description = text(getString(R.string.app_description), 16, MUTED, false);
        description.setLineSpacing(dp(4), 1.0f);
        LinearLayout.LayoutParams descriptionParams = matchWrap();
        descriptionParams.topMargin = dp(12);
        content.addView(description, descriptionParams);

        Button scanQr = button(getString(R.string.scan_qr_button), ACCENT);
        scanQr.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams scanParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        scanParams.gravity = Gravity.CENTER_HORIZONTAL;
        scanParams.topMargin = dp(32);
        content.addView(scanQr, scanParams);
        scanQr.setOnClickListener(view -> startQrScanner());

        TextView orEnter = text(getString(R.string.receiver_url_label), 14, MUTED, false);
        LinearLayout.LayoutParams orParams = matchWrap();
        orParams.topMargin = dp(24);
        content.addView(orEnter, orParams);

        receiverInput = new EditText(this);
        receiverInput.setSingleLine(true);
        receiverInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        receiverInput.setHint(R.string.receiver_url_hint);
        receiverInput.setHintTextColor(MUTED);
        receiverInput.setTextColor(FOREGROUND);
        receiverInput.setPadding(dp(14), dp(14), dp(14), dp(14));
        receiverInput.setBackgroundTintList(ColorStateList.valueOf(MUTED));
        LinearLayout.LayoutParams inputParams = matchWrap();
        inputParams.topMargin = dp(10);
        content.addView(receiverInput, inputParams);

        Button start = button(getString(R.string.start_scanning_button), Color.rgb(30, 41, 59));
        LinearLayout.LayoutParams startParams = matchWrap();
        startParams.topMargin = dp(16);
        content.addView(start, startParams);
        start.setOnClickListener(view -> startScanner(receiverInput.getText().toString()));

        TextView footer = text(getString(R.string.app_footer), 13, MUTED, false);
        footer.setLineSpacing(dp(3), 1.0f);
        LinearLayout.LayoutParams footerParams = matchWrap();
        footerParams.topMargin = dp(28);
        content.addView(footer, footerParams);

        return scroll;
    }

    private void startQrScanner() {
        debugLog(Log.INFO, "Launching QR-code scanner activity");
        ScanOptions options = new ScanOptions()
                .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                .setPrompt(getString(R.string.qr_scan_prompt))
                .setBeepEnabled(false)
                .setOrientationLocked(false);
        qrScanner.launch(options);
    }

    private void onQrScanned(ScanIntentResult result) {
        String contents = result.getContents();
        if (contents == null) {
            debugLog(Log.WARN, "QR scanner returned no result (cancelled or unreadable)");
            return;
        }
        debugLog(Log.INFO, "QR scan completed; content length=" + contents.length());
        receiverInput.setText(contents);
        startScanner(contents);
    }

    private void startScanner(String value) {
        debugLog(Log.INFO, "Preparing scanner; input length=" + (value == null ? 0 : value.length()));
        try {
            launchScanner(toLocalScannerUri(value));
        } catch (IllegalArgumentException error) {
            debugLog(Log.ERROR, "Could not prepare scanner from QR/input", error);
            Toast.makeText(this, error.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private Uri toLocalScannerUri(String value) {
        String trimmed = value == null ? "" : value.trim();
        Uri.Builder target = new Uri.Builder().scheme(SCANNER_SCHEME).authority("scan");
        if (trimmed.isEmpty()) return target.build();

        Uri source = Uri.parse(trimmed);
        String scheme = source.getScheme();
        if ("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme)) {
            String endpoint = source.getQueryParameter("endpoint");
            if (endpoint != null && !endpoint.trim().isEmpty()) {
                target.appendQueryParameter("endpoint", requireValidEndpoint(endpoint));
            }
            for (String name : source.getQueryParameterNames()) {
                if ("endpoint".equals(name)) continue;
                for (String parameter : source.getQueryParameters(name)) {
                    target.appendQueryParameter(name, parameter);
                }
            }
        } else {
            target.appendQueryParameter("endpoint", requireValidEndpoint(trimmed));
        }
        return target.build();
    }

    private String requireValidEndpoint(String endpoint) {
        String candidate = endpoint == null ? "" : endpoint.trim();
        if (candidate.isEmpty() || !NativeIroh.isValidEndpoint(candidate)) {
            throw new IllegalArgumentException(getString(R.string.invalid_endpoint));
        }
        return candidate;
    }

    private void launchScanner(Uri uri) {
        String endpoint = uri == null ? null : uri.getQueryParameter("endpoint");
        String formats = uri == null ? null : uri.getQueryParameter("formats");
        debugLog(Log.INFO, "Launching native ScannerActivity; connected=" + (endpoint != null));
        startActivity(new Intent(this, ScannerActivity.class)
                .putExtra(ScannerActivity.EXTRA_ENDPOINT, endpoint)
                .putExtra(ScannerActivity.EXTRA_FORMATS, formats));
    }

    private static void debugLog(int priority, String message) {
        if (BuildConfig.DEBUG) Log.println(priority, TAG, message);
    }

    private static void debugLog(int priority, String message, Throwable error) {
        if (BuildConfig.DEBUG) {
            Log.println(priority, TAG, message + "\n" + Log.getStackTraceString(error));
        }
    }

    private static String describeUri(Uri uri) {
        if (uri == null) return "no URI";
        return uri.getScheme() + "://" + uri.getHost() + uri.getPath()
                + " endpointPresent=" + (uri.getQueryParameter("endpoint") != null);
    }

    private TextView text(String value, int sizeSp, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(sizeSp);
        view.setTextColor(color);
        if (bold) view.setTypeface(view.getTypeface(), android.graphics.Typeface.BOLD);
        return view;
    }

    private Button button(String label, int color) {
        MaterialButton view = new MaterialButton(this);
        view.setText(label);
        view.setTextColor(Color.WHITE);
        view.setAllCaps(false);
        view.setTextSize(16);
        view.setBackgroundTintList(ColorStateList.valueOf(color));
        return view;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
