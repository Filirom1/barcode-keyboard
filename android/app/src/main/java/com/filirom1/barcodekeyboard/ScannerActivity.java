package com.filirom1.barcodekeyboard;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.app.PendingIntent;
import android.net.Uri;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.net.wifi.WifiManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.zxing.BarcodeFormat;
import com.journeyapps.barcodescanner.BarcodeCallback;
import com.journeyapps.barcodescanner.BarcodeResult;
import com.journeyapps.barcodescanner.DecoratedBarcodeView;
import com.journeyapps.barcodescanner.DefaultDecoderFactory;
import com.journeyapps.barcodescanner.camera.CameraSettings;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

public final class ScannerActivity extends AppCompatActivity {
    public static final String EXTRA_ENDPOINT = "com.filirom1.barcodekeyboard.ENDPOINT";
    public static final String EXTRA_FORMATS = "com.filirom1.barcodekeyboard.FORMATS";

    private static final String TAG = "BarcodeKeyboard";
    private static final int BACKGROUND = Color.rgb(11, 18, 32);
    private static final int PANEL = Color.rgb(30, 41, 59);
    private static final int FOREGROUND = Color.rgb(241, 245, 249);
    private static final int MUTED = Color.rgb(148, 163, 184);
    private static final int ACCENT = Color.rgb(59, 130, 246);
    private static final long CONNECTED_DEDUP_MS = 5_000;
    private static final int MAX_HISTORY = 5_000;
    private static final String PREFS_NAME = "native-scanner";
    private static final String PREF_FORMATS = "formats";
    private static final String PREF_HISTORY = "history";
    private static final Set<String> DEFAULT_FORMATS = Collections.unmodifiableSet(
            new LinkedHashSet<>(Arrays.asList("ean13", "ean8", "upca", "code39", "code128")));
    private static final List<FormatOption> FORMAT_OPTIONS = Collections.unmodifiableList(Arrays.asList(
            new FormatOption("ean13", R.string.format_ean13, BarcodeFormat.EAN_13),
            new FormatOption("ean8", R.string.format_ean8, BarcodeFormat.EAN_8),
            new FormatOption("upca", R.string.format_upca, BarcodeFormat.UPC_A),
            new FormatOption("upce", R.string.format_upce, BarcodeFormat.UPC_E),
            new FormatOption("code39", R.string.format_code39, BarcodeFormat.CODE_39),
            new FormatOption("code128", R.string.format_code128, BarcodeFormat.CODE_128),
            new FormatOption("qrcode", R.string.format_qrcode, BarcodeFormat.QR_CODE),
            new FormatOption("pdf417", R.string.format_pdf417, BarcodeFormat.PDF_417),
            new FormatOption("itf", R.string.format_itf, BarcodeFormat.ITF),
            new FormatOption("codabar", R.string.format_codabar, BarcodeFormat.CODABAR),
            new FormatOption("code93", R.string.format_code93, BarcodeFormat.CODE_93),
            new FormatOption("databar", R.string.format_databar,
                    BarcodeFormat.RSS_14, BarcodeFormat.RSS_EXPANDED)));

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService nativeExecutor = Executors.newSingleThreadExecutor();
    private final AtomicLong nativeHandle = new AtomicLong(0);
    private final Object lifecycleLock = new Object();
    private final ArrayList<HistoryEntry> history = new ArrayList<>();
    private final HashSet<String> seenCodes = new HashSet<>();

    private DecoratedBarcodeView barcodeView;
    private TextView connectionStatus;
    private TextView scanStatus;
    private TextView latestCode;
    private String latestCodeValue;
    private TextView historyView;
    private LinearLayout historyEntriesView;
    private LinearLayout historyDialogContent;
    private EditText manualInput;
    private Button torchButton;
    private Button keyboardToggleButton;
    private Button historyButton;
    private TextView historyCountBadge;
    private Button settingsButton;
    private LinearLayout manualRow;
    private SharedPreferences preferences;
    private Set<String> formats = new LinkedHashSet<>(DEFAULT_FORMATS);
    private String prefix = "";
    private String transform = "none";
    private String ignorePattern = "";
    private String dedupMode = "consecutive";
    private int dedupSeconds = 5;
    private String lastLocalCode = "";
    private long lastLocalAt;
    private ActivityResultLauncher<String> cameraPermission;
    private WifiManager.MulticastLock multicastLock;
    private BroadcastReceiver shareChosenReceiver;
    private boolean clearHistoryAfterSharePending;
    private Runnable pendingShareCompletion;

    private String endpoint;
    private String lastSentCode = "";
    private long lastSentAt;
    private String pendingCode;
    private String pendingFormat;
    private HistoryEntry pendingEntry;
    private boolean numericKeyboard = true;
    private boolean nativeReady;
    private boolean sending;
    private boolean torchOn;
    private volatile boolean destroyed;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        endpoint = getIntent().getStringExtra(EXTRA_ENDPOINT);
        preferences = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        loadConfig();
        if (endpoint == null) applySharedFormats(getIntent().getStringExtra(EXTRA_FORMATS));
        loadHistory();
        if (endpoint != null && !NativeIroh.isValidEndpoint(endpoint)) {
            Toast.makeText(this, R.string.invalid_receiver_endpoint, Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        debugLog(Log.INFO, "Native ScannerActivity created; connected=" + (endpoint != null));

        cameraPermission = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(), granted -> {
                    debugLog(Log.INFO, "Camera runtime permission result: granted=" + granted);
                    if (granted) resumeBarcodeView();
                    else scanStatus.setText(R.string.camera_permission_required);
                });

        setContentView(createContent());
        if (endpoint == null) {
            connectionStatus.setText(R.string.local_mode_status);
        } else {
            connectionStatus.setText(R.string.starting_endpoint);
            acquireMulticastLock();
            startNativeEndpoint();
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
            cameraPermission.launch(Manifest.permission.CAMERA);
        }
    }

    private void loadConfig() {
        Set<String> storedFormats = preferences.getStringSet(PREF_FORMATS, null);
        formats = sanitizeFormats(storedFormats == null ? DEFAULT_FORMATS : storedFormats);
        prefix = preferences.getString("prefix", "");
        transform = preferences.getString("transform", "none");
        ignorePattern = preferences.getString("ignore_pattern", "");
        dedupMode = preferences.getString("dedup_mode", "consecutive");
        dedupSeconds = preferences.getInt("dedup_secs", 5);
        if (!Arrays.asList("none", "upper", "lower", "trim").contains(transform)) transform = "none";
        if (!Arrays.asList("consecutive", "any", "off").contains(dedupMode)) dedupMode = "consecutive";
        if (!Arrays.asList(0, 2, 5, 10, 30, 60).contains(dedupSeconds)) dedupSeconds = 5;
    }

    private Set<String> sanitizeFormats(Iterable<String> candidate) {
        Set<String> result = new LinkedHashSet<>();
        if (candidate != null) {
            for (String value : candidate) {
                if (findFormat(value) != null) result.add(value);
            }
        }
        return result;
    }

    private void applySharedFormats(String value) {
        if (value == null || value.trim().isEmpty()) return;
        Set<String> shared = new LinkedHashSet<>();
        for (String token : value.split(",")) {
            String format = token.trim().toLowerCase(Locale.ROOT);
            if (findFormat(format) != null) shared.add(format);
        }
        if (!shared.isEmpty()) {
            formats = shared;
            saveConfig();
        }
    }

    private void saveConfig() {
        preferences.edit()
                .putStringSet(PREF_FORMATS, new LinkedHashSet<>(formats))
                .putString("prefix", prefix)
                .putString("transform", transform)
                .putString("ignore_pattern", ignorePattern)
                .putString("dedup_mode", dedupMode)
                .putInt("dedup_secs", dedupSeconds)
                .apply();
    }

    private void loadHistory() {
        history.clear();
        String json = preferences.getString(PREF_HISTORY, "[]");
        try {
            JSONArray values = new JSONArray(json);
            for (int i = 0; i < values.length(); i++) {
                JSONObject item = values.optJSONObject(i);
                if (item == null) continue;
                String code = item.optString("code", "");
                if (!code.isEmpty()) {
                    String status = normalizeHistoryStatus(item.optString("status", "unknown"));
                    if ("pending".equals(status) || "sending".equals(status)) status = "failed";
                    history.add(new HistoryEntry(code, normalizeHistoryType(item.optString("type", "barcode")),
                            item.optLong("timestamp", System.currentTimeMillis()), status));
                }
            }
        } catch (JSONException error) {
            debugLog(Log.WARN, "Could not load saved barcode history", error);
        }
    }

    private void saveHistory() {
        JSONArray values = new JSONArray();
        try {
            for (HistoryEntry entry : history) {
                JSONObject item = new JSONObject();
                item.put("code", entry.code);
                item.put("type", entry.type);
                item.put("timestamp", entry.timestamp);
                item.put("status", entry.status);
                values.put(item);
            }
            preferences.edit().putString(PREF_HISTORY, values.toString()).apply();
        } catch (JSONException error) {
            debugLog(Log.ERROR, "Could not save barcode history", error);
        }
        updateHistorySummary();
        renderHistoryEntries();
    }

    private HistoryEntry addToHistory(String code, String type) {
        HistoryEntry entry = new HistoryEntry(code, type, System.currentTimeMillis(),
                endpoint == null ? "local" : "pending");
        history.add(0, entry);
        while (history.size() > MAX_HISTORY) history.remove(history.size() - 1);
        saveHistory();
        return entry;
    }

    private void updateHistorySummary() {
        if (historyButton != null) {
            historyButton.setContentDescription(getResources().getQuantityString(
                    R.plurals.history_count_description, history.size(), history.size()));
        }
        if (historyCountBadge != null) {
            historyCountBadge.setVisibility(history.isEmpty() ? View.GONE : View.VISIBLE);
            historyCountBadge.setText(history.size() > 99 ? "99+" : Integer.toString(history.size()));
        }
        if (historyView != null) {
            historyView.setText(history.isEmpty() ? "" : getString(R.string.recent_prefix)
                    + history.subList(0, Math.min(3, history.size())).stream()
                    .map(entry -> entry.code).collect(java.util.stream.Collectors.joining("  ·  ")));
        }
    }

    private FormatOption findFormat(String key) {
        for (FormatOption option : FORMAT_OPTIONS) {
            if (option.key.equals(key)) return option;
        }
        return null;
    }

    private List<BarcodeFormat> selectedBarcodeFormats() {
        List<BarcodeFormat> result = new ArrayList<>();
        for (FormatOption option : FORMAT_OPTIONS) {
            if (formats.contains(option.key)) result.addAll(Arrays.asList(option.zxingFormats));
        }
        return result;
    }

    private void configureDecoder() {
        if (barcodeView == null) return;
        List<BarcodeFormat> selected = selectedBarcodeFormats();
        barcodeView.setDecoderFactory(new DefaultDecoderFactory(selected));
        if (selected.isEmpty()) {
            barcodeView.setStatusText(getString(R.string.enable_a_format));
            return;
        }
        barcodeView.setStatusText(getString(R.string.point_camera));
        barcodeView.decodeContinuous(new BarcodeCallback() {
            @Override
            public void barcodeResult(BarcodeResult result) {
                String code = result.getText();
                if (code != null && !code.isEmpty()) {
                    onBarcodeDetected(code, formatKey(result.getBarcodeFormat()));
                }
            }
        });
    }

    private void addAction(LinearLayout row, View action) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(48), 1);
        if (row.getChildCount() > 0) params.leftMargin = dp(6);
        row.addView(action, params);
    }

    private View createContent() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BACKGROUND);
        root.setPadding(dp(16), dp(12), dp(16), dp(16));

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        Button back = button("‹", PANEL);
        back.setTextSize(28);
        back.setContentDescription(getString(R.string.back_content_description));
        header.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));
        back.setOnClickListener(view -> finish());

        TextView title = text(getString(R.string.scanner_title), 20, FOREGROUND, true);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        titleParams.leftMargin = dp(12);
        header.addView(title, titleParams);
        root.addView(header, matchWrap());

        connectionStatus = text("", 13, MUTED, false);
        connectionStatus.setGravity(Gravity.CENTER);
        connectionStatus.setPadding(dp(8), dp(8), dp(8), dp(8));
        root.addView(connectionStatus, matchWrap());

        barcodeView = new DecoratedBarcodeView(this);
        CameraSettings cameraSettings = new CameraSettings();
        cameraSettings.setAutoFocusEnabled(true);
        cameraSettings.setContinuousFocusEnabled(true);
        cameraSettings.setFocusMode(CameraSettings.FocusMode.CONTINUOUS);
        cameraSettings.setBarcodeSceneModeEnabled(true);
        debugLog(Log.INFO, "Native camera settings: autofocus=true, focusMode=CONTINUOUS");
        barcodeView.setCameraSettings(cameraSettings);
        configureDecoder();
        LinearLayout.LayoutParams previewParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1);
        previewParams.topMargin = dp(8);
        previewParams.bottomMargin = dp(12);
        root.addView(barcodeView, previewParams);

        latestCode = text(getString(R.string.no_barcode_scanned), 17, FOREGROUND, true);
        latestCode.setTextIsSelectable(true);
        root.addView(latestCode, matchWrap());

        scanStatus = text(getString(R.string.ready_to_scan), 13, MUTED, false);
        LinearLayout.LayoutParams statusParams = matchWrap();
        statusParams.topMargin = dp(4);
        root.addView(scanStatus, statusParams);

        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams actionsParams = matchWrap();
        actionsParams.topMargin = dp(12);
        root.addView(actions, actionsParams);

        MaterialButton torchIconButton = (MaterialButton) button("", PANEL);
        torchIconButton.setIconResource(R.drawable.ic_flash);
        torchIconButton.setIconSize(dp(24));
        torchIconButton.setIconPadding(0);
        torchIconButton.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_START);
        torchButton = torchIconButton;
        updateTorchButton();
        addAction(actions, torchButton);
        torchButton.setOnClickListener(view -> toggleTorch());

        Button copyButton = button(R.string.copy_button, ACCENT);
        addAction(actions, copyButton);
        copyButton.setOnClickListener(view -> copyLatestCode());

        FrameLayout historyAction = new FrameLayout(this);
        historyButton = button(R.string.history_title, PANEL);
        historyButton.setGravity(Gravity.CENTER);
        historyButton.setMaxLines(1);
        historyButton.setEllipsize(android.text.TextUtils.TruncateAt.END);
        historyButton.setPadding(dp(24), 0, dp(24), 0);
        historyAction.addView(historyButton, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        historyButton.setOnClickListener(view -> showHistoryDialog());

        historyCountBadge = text("", 10, Color.WHITE, true);
        historyCountBadge.setGravity(Gravity.CENTER);
        historyCountBadge.setPadding(dp(5), dp(2), dp(5), dp(2));
        historyCountBadge.setMinWidth(dp(18));
        GradientDrawable badgeBackground = new GradientDrawable();
        badgeBackground.setColor(ACCENT);
        badgeBackground.setCornerRadius(dp(12));
        historyCountBadge.setBackground(badgeBackground);
        FrameLayout.LayoutParams badgeParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(18), Gravity.END | Gravity.CENTER_VERTICAL);
        badgeParams.rightMargin = dp(6);
        historyAction.addView(historyCountBadge, badgeParams);
        addAction(actions, historyAction);

        if (endpoint == null) {
            settingsButton = button(R.string.settings_button, PANEL);
            addAction(actions, settingsButton);
            settingsButton.setOnClickListener(view -> showSettingsDialog());
        }

        manualInput = new EditText(this);
        manualInput.setSingleLine(true);
        manualInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        manualInput.setTextColor(FOREGROUND);
        manualInput.setHintTextColor(MUTED);
        manualInput.setHint(R.string.manual_hint);
        manualInput.setPadding(dp(12), 0, dp(12), 0);
        manualInput.setBackgroundTintList(android.content.res.ColorStateList.valueOf(MUTED));
        manualInput.setImeOptions(EditorInfo.IME_ACTION_SEND);
        manualInput.setOnEditorActionListener((view, actionId, event) -> {
            boolean submit = actionId == EditorInfo.IME_ACTION_SEND
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN);
            if (submit) {
                submitManualCode();
                return true;
            }
            return false;
        });
        manualRow = new LinearLayout(this);
        manualRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams manualRowParams = matchWrap();
        manualRowParams.topMargin = dp(8);
        root.addView(manualRow, manualRowParams);
        manualRow.addView(manualInput, new LinearLayout.LayoutParams(0, dp(52), 1));
        keyboardToggleButton = button(R.string.keyboard_text_button, PANEL);
        LinearLayout.LayoutParams keyboardParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(48));
        keyboardParams.leftMargin = dp(4);
        manualRow.addView(keyboardToggleButton, keyboardParams);
        keyboardToggleButton.setOnClickListener(view -> toggleManualKeyboard());
        Button submitButton = button(endpoint == null ? R.string.record_button : R.string.send_button, PANEL);
        LinearLayout.LayoutParams submitParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(48));
        submitParams.leftMargin = dp(8);
        manualRow.addView(submitButton, submitParams);
        submitButton.setOnClickListener(view -> submitManualCode());

        historyView = text("", 12, MUTED, false);
        historyView.setMaxLines(3);
        historyView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams historyParams = matchWrap();
        historyParams.topMargin = dp(8);
        root.addView(historyView, historyParams);
        updateHistorySummary();

        return root;
    }

    private void showSettingsDialog() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(8), dp(20), dp(8));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(form);

        addDialogLabel(form, R.string.formats_label);
        List<CheckBox> formatChecks = new ArrayList<>();
        for (FormatOption option : FORMAT_OPTIONS) {
            CheckBox check = new CheckBox(this);
            check.setText(option.labelResource);
            check.setTextColor(FOREGROUND);
            check.setChecked(formats.contains(option.key));
            form.addView(check, matchWrap());
            formatChecks.add(check);
        }

        addDialogLabel(form, R.string.prefix_label);
        EditText prefixField = dialogInput(R.string.prefix_hint);
        prefixField.setText(prefix);
        form.addView(prefixField, matchWrap());

        addDialogLabel(form, R.string.transform_label);
        Spinner transformSpinner = dialogSpinner(R.array.transform_options);
        transformSpinner.setSelection(indexOf(new String[]{"none", "upper", "lower", "trim"}, transform));
        form.addView(transformSpinner, matchWrap());

        addDialogLabel(form, R.string.ignore_label);
        EditText ignoreField = dialogInput(R.string.ignore_hint);
        ignoreField.setText(ignorePattern);
        form.addView(ignoreField, matchWrap());

        addDialogLabel(form, R.string.dedup_label);
        Spinner dedupSpinner = dialogSpinner(R.array.dedup_options);
        dedupSpinner.setSelection(indexOf(new String[]{"consecutive", "any", "off"}, dedupMode));
        form.addView(dedupSpinner, matchWrap());
        Spinner secondsSpinner = dialogSpinner(R.array.dedup_seconds_options);
        secondsSpinner.setSelection(indexOf(new int[]{0, 2, 5, 10, 30, 60}, dedupSeconds));
        LinearLayout.LayoutParams secondsParams = matchWrap();
        secondsParams.topMargin = dp(6);
        form.addView(secondsSpinner, secondsParams);

        Button reset = button(R.string.reset_button, PANEL);
        LinearLayout.LayoutParams resetParams = matchWrap();
        resetParams.topMargin = dp(12);
        form.addView(reset, resetParams);

        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.settings_title)
                .setView(scroll)
                .setPositiveButton(R.string.save_button, null)
                .setNeutralButton(R.string.share_scanner_button, null)
                .setNegativeButton(R.string.close_button, null)
                .create();
        Runnable applySettings = () -> {
            Set<String> selected = new LinkedHashSet<>();
            for (int i = 0; i < FORMAT_OPTIONS.size(); i++) {
                if (formatChecks.get(i).isChecked()) selected.add(FORMAT_OPTIONS.get(i).key);
            }
            formats = selected;
            prefix = prefixField.getText().toString();
            transform = new String[]{"none", "upper", "lower", "trim"}[transformSpinner.getSelectedItemPosition()];
            ignorePattern = ignoreField.getText().toString();
            dedupMode = new String[]{"consecutive", "any", "off"}[dedupSpinner.getSelectedItemPosition()];
            dedupSeconds = new int[]{0, 2, 5, 10, 30, 60}[secondsSpinner.getSelectedItemPosition()];
            saveConfig();
            refreshDecoder();
        };
        dialog.setOnShowListener(ignored -> {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
                applySettings.run();
                Toast.makeText(this, R.string.settings_saved, Toast.LENGTH_SHORT).show();
                dialog.dismiss();
            });
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(view -> {
                applySettings.run();
                shareScannerLink();
            });
        });
        reset.setOnClickListener(view -> confirmResetSettings(dialog));
        dialog.show();
    }

    private void confirmResetSettings(AlertDialog settingsDialog) {
        new MaterialAlertDialogBuilder(this)
                .setMessage(R.string.confirm_reset_settings)
                .setNegativeButton(R.string.cancel_button, null)
                .setPositiveButton(R.string.reset_button, (dialog, which) -> {
                    preferences.edit().remove(PREF_FORMATS).remove("prefix").remove("transform")
                            .remove("ignore_pattern").remove("dedup_mode").remove("dedup_secs").apply();
                    loadConfig();
                    refreshDecoder();
                    settingsDialog.dismiss();
                    showSettingsDialog();
                }).show();
    }

    private void refreshDecoder() {
        if (barcodeView == null) return;
        boolean cameraGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED;
        if (cameraGranted) barcodeView.pause();
        configureDecoder();
        if (cameraGranted && !selectedBarcodeFormats().isEmpty()) barcodeView.resume();
    }

    private void shareScannerLink() {
        Uri.Builder builder = Uri.parse("https://filirom1.github.io/barcode-keyboard/scanner.html")
                .buildUpon();
        if (!formats.isEmpty()) {
            builder.appendQueryParameter("formats", String.join(",", formats));
        }
        String link = builder.build().toString();
        shareText(getString(R.string.share_scanner_title), getString(R.string.share_scanner_text) + "\n" + link);
    }

    private void showHistoryDialog() {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(8), dp(16), dp(8));
        historyDialogContent = content;

        EditText titleInput = dialogInput(R.string.share_title_hint);
        if (!history.isEmpty()) content.addView(titleInput, matchWrap());

        Button copyAll = button(R.string.copy_all_button, PANEL);
        LinearLayout.LayoutParams copyParams = matchWrap();
        copyParams.topMargin = dp(8);
        content.addView(copyAll, copyParams);
        copyAll.setOnClickListener(view -> copyHistory());
        if (endpoint != null) {
            TextView note = text(getString(R.string.receiver_dedup_history_note), 12, MUTED, false);
            content.addView(note, matchWrap());
        }
        if (!history.isEmpty()) {
            TextView hint = text(getString(R.string.history_delete_hint), 12, MUTED, false);
            LinearLayout.LayoutParams hintParams = matchWrap();
            hintParams.topMargin = dp(8);
            content.addView(hint, hintParams);
        }

        historyEntriesView = new LinearLayout(this);
        historyEntriesView.setOrientation(LinearLayout.VERTICAL);
        renderHistoryEntries();
        ScrollView list = new ScrollView(this);
        list.addView(historyEntriesView);
        LinearLayout.LayoutParams listParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(360));
        listParams.topMargin = dp(8);
        content.addView(list, listParams);

        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(getResources().getQuantityString(
                        R.plurals.history_dialog_title, history.size(), history.size()))
                .setView(content)
                .setPositiveButton(R.string.share_button, (ignored, which) -> shareHistory(titleInput.getText().toString()))
                .setNeutralButton(R.string.clear_all_button, (ignored, which) -> confirmClearHistory())
                .setNegativeButton(R.string.close_button, null)
                .create();
        content.setTag(dialog);
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(!history.isEmpty());
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(!history.isEmpty());
        copyAll.setEnabled(!history.isEmpty());
    }

    private void renderHistoryEntries() {
        if (historyEntriesView == null) return;
        historyEntriesView.removeAllViews();
        if (history.isEmpty()) {
            TextView empty = text(getString(R.string.history_empty), 14, MUTED, false);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(8), dp(24), dp(8), dp(24));
            historyEntriesView.addView(empty, matchWrap());
            return;
        }
        for (HistoryEntry entry : new ArrayList<>(history)) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(4), 0, dp(4));
            LinearLayout details = new LinearLayout(this);
            details.setOrientation(LinearLayout.VERTICAL);
            TextView code = text(entry.code, 15, FOREGROUND, true);
            details.addView(code, matchWrap());
            String time = android.text.format.DateFormat.getDateFormat(this)
                    .format(new java.util.Date(entry.timestamp)) + " "
                    + android.text.format.DateFormat.getTimeFormat(this)
                    .format(new java.util.Date(entry.timestamp));
            TextView meta = text(getString(R.string.history_item_type_time_status,
                    historyTypeLabel(entry.type), time, historyStatusLabel(entry.status)), 11, MUTED, false);
            details.addView(meta, matchWrap());
            row.addView(details, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            View.OnLongClickListener deleteOnLongPress = view -> {
                confirmDeleteScan(entry, historyDialogContent);
                return true;
            };
            row.setOnLongClickListener(deleteOnLongPress);
            row.setTooltipText(getString(R.string.history_delete_hint));
            details.setOnLongClickListener(deleteOnLongPress);
            code.setOnLongClickListener(deleteOnLongPress);
            meta.setOnLongClickListener(deleteOnLongPress);
            if (endpoint != null && isRetryableStatus(entry.status)) {
                Button retry = button(R.string.retry_button, PANEL);
                LinearLayout.LayoutParams retryParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                retryParams.leftMargin = dp(8);
                row.addView(retry, retryParams);
                retry.setOnClickListener(view -> sendCode(entry.code, historyTypeLabel(entry.type), entry));
            }
            historyEntriesView.addView(row, matchWrap());
        }
    }

    private void confirmDeleteScan(HistoryEntry entry, LinearLayout content) {
        new MaterialAlertDialogBuilder(this)
                .setMessage(R.string.delete_scan_confirm)
                .setNegativeButton(R.string.cancel_button, null)
                .setPositiveButton(R.string.delete_button, (dialog, which) -> {
                    history.remove(entry);
                    if (pendingEntry == entry) {
                        pendingCode = null;
                        pendingFormat = null;
                        pendingEntry = null;
                    }
                    saveHistory();
                    AlertDialog current = (AlertDialog) content.getTag();
                    if (current != null) current.dismiss();
                    showHistoryDialog();
                })
                .show();
    }

    private void confirmClearHistory() {
        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setMessage(R.string.clear_history_confirm)
                .setNegativeButton(R.string.cancel_button, null)
                .setPositiveButton(R.string.clear_all_button, null)
                .create();
        dialog.setOnShowListener(ignored -> {
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(view -> {
                dialog.dismiss();
                showHistoryDialog();
            });
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
                history.clear();
                pendingCode = null;
                pendingFormat = null;
                pendingEntry = null;
                saveHistory();
                Toast.makeText(this, R.string.history_cleared, Toast.LENGTH_SHORT).show();
                dialog.dismiss();
                showHistoryDialog();
            });
        });
        dialog.show();
    }

    private void copyHistory() {
        if (history.isEmpty()) return;
        StringBuilder text = new StringBuilder();
        for (HistoryEntry entry : history) {
            if (text.length() > 0) text.append('\n');
            text.append(entry.code);
        }
        ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.history_title), text.toString()));
        Toast.makeText(this, R.string.history_copied, Toast.LENGTH_SHORT).show();
    }

    private void shareHistory(String customTitle) {
        if (history.isEmpty()) return;
        String title = customTitle.trim();
        if (title.isEmpty()) {
            String date = android.text.format.DateFormat.getDateFormat(this).format(new java.util.Date())
                    + " " + android.text.format.DateFormat.getTimeFormat(this).format(new java.util.Date());
            title = getString(R.string.share_history_subject, getString(R.string.share_history_title), history.size(), date);
        }
        StringBuilder body = new StringBuilder(title).append("\n\n");
        for (HistoryEntry entry : history) body.append(entry.code).append('\n');
        shareText(title, body.toString().trim(), this::confirmClearHistory);
    }

    private void shareText(String title, String body) {
        shareText(title, body, null);
    }

    private void shareText(String title, String body, Runnable afterSuccessfulShare) {
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_SUBJECT, title);
        send.putExtra(Intent.EXTRA_TEXT, body);
        try {
            if (afterSuccessfulShare == null) {
                startActivity(Intent.createChooser(send, title));
            } else {
                unregisterShareChosenReceiver();
                Intent callbackIntent = new Intent("com.filirom1.barcodekeyboard.SHARE_CHOSEN")
                        .setPackage(getPackageName());
                shareChosenReceiver = new BroadcastReceiver() {
                    @Override
                    public void onReceive(Context context, Intent intent) {
                        unregisterShareChosenReceiver();
                        pendingShareCompletion = afterSuccessfulShare;
                        clearHistoryAfterSharePending = true;
                    }
                };
                ContextCompat.registerReceiver(this, shareChosenReceiver,
                        new IntentFilter(callbackIntent.getAction()), ContextCompat.RECEIVER_NOT_EXPORTED);
                PendingIntent callback = PendingIntent.getBroadcast(this, 0, callbackIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                startActivity(Intent.createChooser(send, title, callback.getIntentSender()));
            }
        } catch (android.content.ActivityNotFoundException error) {
            unregisterShareChosenReceiver();
            ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            clipboard.setPrimaryClip(ClipData.newPlainText(title, body));
            Toast.makeText(this, R.string.copied_to_clipboard, Toast.LENGTH_SHORT).show();
            if (afterSuccessfulShare != null) {
                mainHandler.postDelayed(() -> {
                    if (!destroyed) afterSuccessfulShare.run();
                }, 300);
            }
        }
    }

    private void unregisterShareChosenReceiver() {
        if (shareChosenReceiver == null) return;
        unregisterReceiver(shareChosenReceiver);
        shareChosenReceiver = null;
    }

    private void addDialogLabel(LinearLayout parent, int resource) {
        TextView label = text(getString(resource), 13, MUTED, true);
        LinearLayout.LayoutParams params = matchWrap();
        params.topMargin = dp(10);
        parent.addView(label, params);
    }

    private EditText dialogInput(int hintResource) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setTextColor(FOREGROUND);
        input.setHintTextColor(MUTED);
        input.setHint(hintResource);
        input.setBackgroundTintList(android.content.res.ColorStateList.valueOf(MUTED));
        return input;
    }

    private Spinner dialogSpinner(int labelsResource) {
        Spinner spinner = new Spinner(this);
        ArrayAdapter<CharSequence> adapter = ArrayAdapter.createFromResource(
                this, labelsResource, android.R.layout.simple_spinner_item);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        return spinner;
    }

    private int indexOf(String[] values, String target) {
        for (int i = 0; i < values.length; i++) if (values[i].equals(target)) return i;
        return 0;
    }

    private int indexOf(int[] values, int target) {
        for (int i = 0; i < values.length; i++) if (values[i] == target) return i;
        return 2;
    }

    private void onBarcodeDetected(String rawCode, String formatKey) {
        String format = formatLabel(formatKey);
        long now = SystemClock.elapsedRealtime();
        if (endpoint == null) {
            if (matchesIgnore(rawCode) || isDuplicate(rawCode, now)) return;
            recordSeen(rawCode, now);
            String code = prefix + applyTransform(rawCode);
            presentCode(code, format, formatKey);
            scanStatus.setText(getString(R.string.recorded_locally_format, format));
            return;
        }

        if (rawCode.equals(lastSentCode) && now - lastSentAt < CONNECTED_DEDUP_MS) return;
        lastSentCode = rawCode;
        lastSentAt = now;
        HistoryEntry entry = presentCode(rawCode, format, formatKey);
        if (!nativeReady) {
            queuePending(entry, rawCode, format);
            scanStatus.setText(getString(R.string.waiting_for_connection));
            return;
        }
        sendCode(rawCode, format, entry);
    }

    private boolean isDuplicate(String code, long now) {
        if ("off".equals(dedupMode)) return false;
        if ("any".equals(dedupMode)) return seenCodes.contains(code);
        return code.equals(lastLocalCode) && now - lastLocalAt < dedupSeconds * 1_000L;
    }

    private void recordSeen(String code, long now) {
        lastLocalCode = code;
        lastLocalAt = now;
        seenCodes.add(code);
    }

    private boolean matchesIgnore(String code) {
        if (ignorePattern.isEmpty()) return false;
        try {
            return Pattern.compile(ignorePattern).matcher(code).find();
        } catch (PatternSyntaxException ignored) {
            return false;
        }
    }

    private String applyTransform(String code) {
        switch (transform) {
            case "upper": return code.toUpperCase(Locale.ROOT);
            case "lower": return code.toLowerCase(Locale.ROOT);
            case "trim": return code.strip();
            default: return code;
        }
    }

    private String formatKey(BarcodeFormat format) {
        for (FormatOption option : FORMAT_OPTIONS) {
            if (Arrays.asList(option.zxingFormats).contains(format)) return option.key;
        }
        return "barcode";
    }

    private String formatLabel(String formatKey) {
        FormatOption option = findFormat(formatKey);
        return getString(option == null ? R.string.format_barcode : option.labelResource);
    }

    private String legacyFormatKey(String value) {
        for (FormatOption option : FORMAT_OPTIONS) {
            if (getString(option.labelResource).equals(value)) return option.key;
        }
        if ("Manual".equals(value) || "Manuel".equals(value)) return "manual";
        return "barcode";
    }

    private String normalizeHistoryType(String value) {
        if ("manual".equals(value) || "barcode".equals(value) || findFormat(value) != null) return value;
        return legacyFormatKey(value);
    }

    private String historyTypeLabel(String key) {
        if ("manual".equals(key)) return getString(R.string.manual_type);
        return formatLabel(key);
    }

    private String normalizeHistoryStatus(String status) {
        if (Arrays.asList("local", "pending", "sending", "sent", "failed", "not_sent")
                .contains(status)) return status;
        return "unknown";
    }

    private boolean isRetryableStatus(String status) {
        return "failed".equals(status) || "not_sent".equals(status);
    }

    private String historyStatusLabel(String status) {
        switch (status) {
            case "local": return getString(R.string.history_status_local);
            case "pending": return getString(R.string.history_status_pending);
            case "sending": return getString(R.string.history_status_sending);
            case "sent": return getString(R.string.history_status_sent);
            case "failed": return getString(R.string.history_status_failed);
            case "not_sent": return getString(R.string.history_status_not_sent);
            default: return getString(R.string.history_status_unknown);
        }
    }

    private int networkPathLabel(String path) {
        switch (path) {
            case "direct": return R.string.network_path_direct;
            case "relay": return R.string.network_path_relay;
            case "other": return R.string.network_path_other;
            default: return R.string.network_path_unknown;
        }
    }

    private HistoryEntry presentCode(String code, String format, String formatKey) {
        latestCodeValue = code;
        latestCode.setText(code);
        if (endpoint != null) scanStatus.setText(getString(R.string.scanned_format, format));
        return addToHistory(code, formatKey);
    }

    private void toggleManualKeyboard() {
        numericKeyboard = !numericKeyboard;
        manualInput.setInputType(numericKeyboard
                ? InputType.TYPE_CLASS_NUMBER
                : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        manualInput.setImeOptions(EditorInfo.IME_ACTION_SEND);
        keyboardToggleButton.setText(numericKeyboard
                ? R.string.keyboard_text_button : R.string.keyboard_numeric_button);
        manualInput.requestFocus();
        ((InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE))
                .showSoftInput(manualInput, InputMethodManager.SHOW_IMPLICIT);
    }

    private void submitManualCode() {
        String rawCode = manualInput.getText().toString().trim();
        if (rawCode.isEmpty()) return;
        ((InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE))
                .hideSoftInputFromWindow(manualInput.getWindowToken(), 0);
        manualInput.clearFocus();
        manualInput.setText("");
        String manualFormat = getString(R.string.manual_type);
        if (endpoint == null) {
            recordSeen(rawCode, SystemClock.elapsedRealtime());
            presentCode(prefix + applyTransform(rawCode), manualFormat, "manual");
            scanStatus.setText(R.string.recorded_locally);
        } else {
            long now = SystemClock.elapsedRealtime();
            lastSentCode = rawCode;
            lastSentAt = now;
            HistoryEntry entry = presentCode(rawCode, manualFormat, "manual");
            if (!nativeReady) {
                queuePending(entry, rawCode, manualFormat);
                scanStatus.setText(R.string.waiting_for_connection);
            } else {
                sendCode(rawCode, manualFormat, entry);
            }
        }
    }

    private void queuePending(HistoryEntry entry, String code, String format) {
        if (pendingEntry != null && pendingEntry != entry) pendingEntry.status = "not_sent";
        pendingEntry = entry;
        pendingCode = code;
        pendingFormat = format;
        entry.status = "pending";
        saveHistory();
    }

    private void sendCode(String code, String format, HistoryEntry entry) {
        if (destroyed) return;
        if (sending) {
            entry.status = "not_sent";
            saveHistory();
            return;
        }
        long handle = nativeHandle.get();
        if (handle == 0) {
            entry.status = "failed";
            saveHistory();
            scanStatus.setText(R.string.waiting_for_connection);
            return;
        }
        sending = true;
        entry.status = "sending";
        saveHistory();
        scanStatus.setText(getString(R.string.sending_format, format));
        nativeExecutor.execute(() -> {
            String error = null;
            String path = "unknown";
            try {
                String response = NativeIroh.connect(handle, endpoint, code);
                if (response != null && response.startsWith("ok:")) {
                    error = null;
                    path = response.substring(3);
                } else if (response != null && response.startsWith("error:")) {
                    error = response.substring(6);
                } else {
                    error = response == null ? "Native Iroh returned no result" : response;
                }
            } catch (RuntimeException failure) {
                error = failure.getMessage();
            }
            String result = error;
            String sentPath = path;
            mainHandler.post(() -> {
                if (destroyed) return;
                sending = false;
                entry.status = result == null ? "sent" : "failed";
                saveHistory();
                if (result == null) {
                    scanStatus.setText(getString(R.string.sent_to_receiver_path_format, format,
                            getString(networkPathLabel(sentPath))));
                } else {
                    scanStatus.setText(getString(R.string.send_failed_format, result));
                    debugLog(Log.WARN, "Failed to send barcode; details are shown in the scanner status.");
                }
            });
        });
    }

    private void startNativeEndpoint() {
        nativeExecutor.execute(() -> {
            long handle;
            try {
                handle = NativeIroh.createNode();
                if (handle == 0) throw new IllegalStateException("Iroh returned an empty endpoint handle");
            } catch (RuntimeException failure) {
                String message = failure.getMessage() == null ? failure.toString() : failure.getMessage();
                debugLog(Log.ERROR, "Could not start Iroh endpoint: " + message);
                mainHandler.post(() -> {
                    if (!destroyed) {
                        if (pendingEntry != null) {
                            pendingEntry.status = "failed";
                            pendingCode = null;
                            pendingFormat = null;
                            pendingEntry = null;
                            saveHistory();
                        }
                        connectionStatus.setText(getString(R.string.connection_failed_format, message));
                        scanStatus.setText(R.string.scan_not_sent);
                    }
                });
                return;
            }

            synchronized (lifecycleLock) {
                if (destroyed) {
                    NativeIroh.closeNode(handle);
                    return;
                }
                nativeHandle.set(handle);
            }
            mainHandler.post(() -> {
                if (destroyed) return;
                nativeReady = true;
                connectionStatus.setText(R.string.ready_to_send);
                scanStatus.setText(R.string.point_camera);
                String queued = pendingCode;
                String queuedFormat = pendingFormat;
                HistoryEntry queuedEntry = pendingEntry;
                pendingCode = null;
                pendingFormat = null;
                pendingEntry = null;
                if (queued != null && queuedEntry != null) sendCode(queued,
                        queuedFormat == null ? getString(R.string.format_barcode) : queuedFormat, queuedEntry);
            });
        });
    }

    private void updateTorchButton() {
        if (torchButton == null) return;
        torchButton.setContentDescription(getString(torchOn ? R.string.torch_on : R.string.torch_off));
        if (torchButton instanceof MaterialButton materialButton) {
            int tint = torchOn ? Color.rgb(251, 191, 36) : MUTED;
            materialButton.setIconTint(android.content.res.ColorStateList.valueOf(tint));
        }
    }

    private void toggleTorch() {
        if (barcodeView == null) return;
        try {
            if (torchOn) barcodeView.setTorchOff();
            else barcodeView.setTorchOn();
            torchOn = !torchOn;
            updateTorchButton();
        } catch (RuntimeException error) {
            scanStatus.setText(R.string.torch_unavailable);
            debugLog(Log.WARN, "Could not change torch state", error);
        }
    }

    private void copyLatestCode() {
        String code = latestCodeValue;
        if (code == null || code.isEmpty()) {
            Toast.makeText(this, R.string.copy_first, Toast.LENGTH_SHORT).show();
            return;
        }
        ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.scanner_title), code));
        Toast.makeText(this, R.string.barcode_copied, Toast.LENGTH_SHORT).show();
    }

    private void acquireMulticastLock() {
        try {
            WifiManager wifi = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
            multicastLock = wifi.createMulticastLock("barcode-keyboard-iroh");
            multicastLock.setReferenceCounted(false);
            multicastLock.acquire();
        } catch (RuntimeException error) {
            debugLog(Log.WARN, "Could not acquire Wi-Fi multicast lock", error);
        }
    }

    private void resumeBarcodeView() {
        if (barcodeView == null || destroyed) return;
        if (selectedBarcodeFormats().isEmpty()) {
            barcodeView.setStatusText(getString(R.string.enable_a_format));
            return;
        }
        try {
            barcodeView.resume();
            scanStatus.setText(R.string.point_camera);
        } catch (RuntimeException error) {
            scanStatus.setText(getString(R.string.camera_start_failed_format, error.getMessage()));
            debugLog(Log.ERROR, "Could not resume native barcode camera", error);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (shareChosenReceiver != null) unregisterShareChosenReceiver();
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) {
            resumeBarcodeView();
        }
        if (clearHistoryAfterSharePending) {
            clearHistoryAfterSharePending = false;
            Runnable completion = pendingShareCompletion;
            pendingShareCompletion = null;
            mainHandler.postDelayed(() -> {
                if (!destroyed && completion != null) completion.run();
            }, 300);
        }
    }

    @Override
    protected void onPause() {
        if (barcodeView != null) barcodeView.pause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        long handle;
        synchronized (lifecycleLock) {
            destroyed = true;
            handle = nativeHandle.getAndSet(0);
        }
        if (handle != 0) {
            nativeExecutor.execute(() -> {
                try {
                    NativeIroh.closeNode(handle);
                } catch (RuntimeException error) {
                    debugLog(Log.WARN, "Could not close native Iroh endpoint", error);
                }
            });
        }
        nativeExecutor.shutdown();
        unregisterShareChosenReceiver();
        if (multicastLock != null && multicastLock.isHeld()) multicastLock.release();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        super.onDestroy();
    }

    private static final class FormatOption {
        final String key;
        final int labelResource;
        final BarcodeFormat[] zxingFormats;

        FormatOption(String key, int labelResource, BarcodeFormat... zxingFormats) {
            this.key = key;
            this.labelResource = labelResource;
            this.zxingFormats = zxingFormats;
        }
    }

    private static final class HistoryEntry {
        final String code;
        final String type;
        final long timestamp;
        String status;

        HistoryEntry(String code, String type, long timestamp, String status) {
            this.code = code;
            this.type = type;
            this.timestamp = timestamp;
            this.status = status;
        }
    }

    private Button button(int labelResource, int color) {
        return button(getString(labelResource), color);
    }

    private Button button(String label, int color) {
        MaterialButton view = new MaterialButton(this);
        view.setText(label);
        view.setTextColor(Color.WHITE);
        view.setAllCaps(false);
        view.setTextSize(14);
        view.setBackgroundTintList(android.content.res.ColorStateList.valueOf(color));
        return view;
    }

    private TextView text(String value, int sizeSp, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(sizeSp);
        view.setTextColor(color);
        if (bold) view.setTypeface(view.getTypeface(), android.graphics.Typeface.BOLD);
        return view;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static void debugLog(int priority, String message) {
        if (BuildConfig.DEBUG) Log.println(priority, TAG, message);
    }

    private static void debugLog(int priority, String message, Throwable error) {
        if (BuildConfig.DEBUG) {
            Log.println(priority, TAG, message + "\n" + Log.getStackTraceString(error));
        }
    }
}
