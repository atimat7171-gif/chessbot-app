package com.antigem.chessbot;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Control center and live diagnostic console for ChessBot:
 * displays board/FEN state, Stockfish UCI evaluation, safe move confirmation/recovery controls,
 * and a filterable structured event log.
 */
public class MainActivity extends Activity implements BotLog.Listener {
    private static final long[] TIME_PRESETS = {300L, 700L, 1500L, 3000L};

    private enum LogFilter {
        ALL, MOVES, ERRORS
    }

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private long movetimeMs = 700L;
    private int timeIndex = 1;
    private boolean confirmMode;
    private boolean autoScroll = true;
    private LogFilter filter = LogFilter.ALL;
    private volatile boolean selfTestRunning;
    private long lastRenderedSeq = -1L;
    private int lastRenderedCount = -1;
    private LogFilter lastRenderedFilter;
    private String lastBoardText = "";
    private String lastEngineText = "";
    private String lastFenText = "";

    private TextView statusBadge;
    private TextView infoView;
    private Button accBtn;
    private Button ovBtn;
    private Button pauseBtn;
    private Button timeBtn;
    private Button testBtn;
    private CheckBox confirmCheck;

    private LinearLayout confirmCard;
    private TextView confirmText;

    private TextView boardView;
    private TextView engineView;
    private TextView fenView;

    private TextView logHeader;
    private Button filterBtn;
    private Button autoScrollBtn;
    private ScrollView logScroll;
    private TextView logView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        BotLog.setUiDispatcher(uiHandler::post);

        ScrollView pageScroll = new ScrollView(this);
        pageScroll.setBackgroundColor(0xFF0B1220);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(14);
        root.setPadding(pad, dp(18), pad, dp(24));
        pageScroll.addView(root);

        // Header
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText("ChessBot Console");
        title.setTextSize(21);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(0xFFF8FAFC);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        title.setLayoutParams(titleLp);
        header.addView(title);

        statusBadge = new TextView(this);
        statusBadge.setTextSize(11);
        statusBadge.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        statusBadge.setTextColor(0xFFFFFFFF);
        statusBadge.setPadding(dp(10), dp(4), dp(10), dp(4));
        statusBadge.setBackground(pill(0xFF334155, 10));
        header.addView(statusBadge);
        root.addView(header);

        // Permissions & Live Summary Card
        LinearLayout permCard = card();
        infoView = new TextView(this);
        infoView.setTextSize(12);
        infoView.setTypeface(Typeface.MONOSPACE);
        infoView.setTextColor(0xFFCBD5E1);
        permCard.addView(infoView);

        LinearLayout permRow = rowLayout(dp(8));
        accBtn = actionBtn("1. Accessibility", 0xFF1E293B, v ->
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        ovBtn = actionBtn("2. Overlay", 0xFF1E293B, v ->
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName()))));
        permRow.addView(accBtn, weightedLp(1f, dp(6)));
        permRow.addView(ovBtn, weightedLp(1f, 0));
        permCard.addView(permRow);
        root.addView(permCard);

        // Controls Card
        LinearLayout ctrlCard = card();
        LinearLayout row1 = rowLayout(0);
        row1.addView(actionBtn("Play White", 0xFF0F766E, v -> startBot(true)), weightedLp(1f, dp(6)));
        row1.addView(actionBtn("Play Black", 0xFF1E40AF, v -> startBot(false)), weightedLp(1f, dp(6)));
        pauseBtn = actionBtn("Pause", 0xFF475569, v -> sendServiceAction(BotService.ACTION_TOGGLE_PAUSE));
        row1.addView(pauseBtn, weightedLp(0.9f, dp(6)));
        row1.addView(actionBtn("Stop", 0xFF991B1B, v -> sendServiceAction(BotService.ACTION_STOP)),
                weightedLp(0.8f, 0));
        ctrlCard.addView(row1);

        LinearLayout row2 = rowLayout(dp(8));
        row2.addView(actionBtn("Resync", 0xFF1D4ED8, v -> {
            if (!BotLog.getState().running) {
                Toast.makeText(this, "Bot is not running", Toast.LENGTH_SHORT).show();
                return;
            }
            sendServiceAction(BotService.ACTION_RESYNC);
        }), weightedLp(1f, dp(6)));

        timeBtn = actionBtn("Time: 700ms", 0xFF334155, v -> cycleThinkTime());
        row2.addView(timeBtn, weightedLp(1.1f, dp(6)));

        testBtn = actionBtn("Test UCI", 0xFF3F3F46, v -> runEngineSelfTest());
        row2.addView(testBtn, weightedLp(0.9f, 0));
        ctrlCard.addView(row2);

        confirmCheck = new CheckBox(this);
        confirmCheck.setText("Confirm move before tapping (safe step mode)");
        confirmCheck.setTextSize(12);
        confirmCheck.setTextColor(0xFFE2E8F0);
        confirmCheck.setPadding(0, dp(6), 0, 0);
        confirmCheck.setOnCheckedChangeListener((btn, checked) -> {
            confirmMode = checked;
            BotLog.updateState(s -> s.confirmBeforeTap = checked);
            if (BotLog.getState().running) {
                Intent i = new Intent(this, BotService.class)
                        .setAction(BotService.ACTION_SET_CONFIRM)
                        .putExtra(BotService.EXTRA_CONFIRM, checked);
                startService(i);
            } else {
                BotLog.log(BotLog.Level.INFO, "UI",
                        "Confirm before tapping set to " + (checked ? "ON" : "OFF"));
            }
        });
        ctrlCard.addView(confirmCheck);
        root.addView(ctrlCard);

        // Pending Confirmation Card
        confirmCard = card();
        confirmCard.setBackground(pill(0xFF14532D, 10));
        confirmCard.setVisibility(View.GONE);

        confirmText = new TextView(this);
        confirmText.setTextColor(0xFFECFDF5);
        confirmText.setTextSize(13);
        confirmText.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        confirmCard.addView(confirmText);

        LinearLayout confirmBtns = rowLayout(dp(8));
        confirmBtns.addView(actionBtn("Confirm & Tap", 0xFF16A34A,
                v -> sendServiceAction(BotService.ACTION_CONFIRM_MOVE)), weightedLp(1.2f, dp(6)));
        confirmBtns.addView(actionBtn("Skip Move", 0xFF9A3412,
                v -> sendServiceAction(BotService.ACTION_SKIP_MOVE)), weightedLp(1f, 0));
        confirmCard.addView(confirmBtns);
        root.addView(confirmCard);

        // Board / Engine / FEN Card
        LinearLayout stateCard = card();
        TextView boardHdr = sectionTitle("Board & Stockfish Engine");
        stateCard.addView(boardHdr);

        LinearLayout splitRow = rowLayout(dp(6));

        boardView = new TextView(this);
        boardView.setTypeface(Typeface.MONOSPACE);
        boardView.setTextSize(11);
        boardView.setTextColor(0xFFE2E8F0);
        boardView.setBackground(pill(0xFF090E17, 8));
        boardView.setPadding(dp(10), dp(8), dp(10), dp(8));
        boardView.setTextIsSelectable(true);
        splitRow.addView(boardView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        engineView = new TextView(this);
        engineView.setTypeface(Typeface.MONOSPACE);
        engineView.setTextSize(11);
        engineView.setTextColor(0xFF93C5FD);
        engineView.setBackground(pill(0xFF090E17, 8));
        engineView.setPadding(dp(10), dp(8), dp(10), dp(8));
        engineView.setTextIsSelectable(true);
        LinearLayout.LayoutParams engLp = weightedLp(1f, 0);
        engLp.setMargins(dp(8), 0, 0, 0);
        engLp.height = ViewGroup.LayoutParams.MATCH_PARENT;
        splitRow.addView(engineView, engLp);
        stateCard.addView(splitRow);

        LinearLayout fenRow = rowLayout(dp(8));
        fenRow.setGravity(Gravity.CENTER_VERTICAL);
        HorizontalScrollView fenScroll = new HorizontalScrollView(this);
        fenScroll.setBackground(pill(0xFF090E17, 8));
        fenScroll.setPadding(dp(8), dp(6), dp(8), dp(6));
        fenView = new TextView(this);
        fenView.setTypeface(Typeface.MONOSPACE);
        fenView.setTextSize(11);
        fenView.setTextColor(0xFFFDE68A);
        fenView.setSingleLine(true);
        fenView.setTextIsSelectable(true);
        fenScroll.addView(fenView);
        fenRow.addView(fenScroll, weightedLp(1f, dp(6)));

        Button copyFenBtn = smallBtn("Copy FEN", 0xFF334155, v -> {
            String fen = BotLog.getState().fen;
            if (fen == null || "-".equals(fen)) {
                Toast.makeText(this, "No FEN captured yet", Toast.LENGTH_SHORT).show();
                return;
            }
            copyToClipboard("ChessBot FEN", fen);
        });
        fenRow.addView(copyFenBtn);
        stateCard.addView(fenRow);
        root.addView(stateCard);

        // Console / Event Log Card
        LinearLayout logCard = card();
        LinearLayout logBar = new LinearLayout(this);
        logBar.setOrientation(LinearLayout.HORIZONTAL);
        logBar.setGravity(Gravity.CENTER_VERTICAL);

        logHeader = sectionTitle("Console Log");
        logBar.addView(logHeader, weightedLp(1f, dp(4)));

        filterBtn = smallBtn("All", 0xFF334155, v -> cycleFilter());
        autoScrollBtn = smallBtn("Auto", 0xFF0F766E, v -> toggleAutoScroll());
        Button copyLogsBtn = smallBtn("Copy", 0xFF334155, v -> copyAllLogs());
        Button clearLogsBtn = smallBtn("Clear", 0xFF7F1D1D, v -> BotLog.clearLogs());

        logBar.addView(filterBtn, wrapMargin(dp(4)));
        logBar.addView(autoScrollBtn, wrapMargin(dp(4)));
        logBar.addView(copyLogsBtn, wrapMargin(dp(4)));
        logBar.addView(clearLogsBtn);
        logCard.addView(logBar);

        logScroll = new ScrollView(this);
        logScroll.setBackground(pill(0xFF070B12, 8));
        LinearLayout.LayoutParams logScrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(260));
        logScrollLp.setMargins(0, dp(8), 0, 0);
        logScroll.setLayoutParams(logScrollLp);
        logScroll.setOnTouchListener((v, ev) -> {
            if (ev.getAction() == MotionEvent.ACTION_DOWN || ev.getAction() == MotionEvent.ACTION_MOVE) {
                v.getParent().requestDisallowInterceptTouchEvent(true);
            }
            return false;
        });

        logView = new TextView(this);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextSize(11);
        logView.setTextColor(0xFFCBD5E1);
        logView.setPadding(dp(10), dp(8), dp(10), dp(8));
        logView.setTextIsSelectable(true);
        logScroll.addView(logView);
        logCard.addView(logScroll);
        root.addView(logCard);

        // Help footer
        TextView help = new TextView(this);
        help.setTextSize(11);
        help.setTextColor(0xFF94A3B8);
        help.setPadding(dp(4), dp(10), dp(4), 0);
        help.setText("Open Chess.com and start a game, then press Play White or Play Black "
                + "(when it is that side's turn, or from start position). The floating panel "
                + "is draggable and lets you Pause, Resync, Confirm moves, or return to this console.\n"
                + "No screen recording or network access is used.");
        root.addView(help);

        setContentView(pageScroll);

        if (BotLog.getEntries().isEmpty()) {
            BotLog.log(BotLog.Level.INFO, "UI", "ChessBot console ready");
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        BotLog.addListener(this);
    }

    @Override
    protected void onStop() {
        BotLog.removeListener(this);
        super.onStop();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshUi();
    }

    @Override
    public void onBotLogUpdated() {
        refreshUi();
    }

    private void startBot(boolean white) {
        if (!isAccessibilityOn()) {
            BotLog.log(BotLog.Level.WARN, "UI", "Cannot start: accessibility service is OFF");
            Toast.makeText(this, "Enable accessibility service first", Toast.LENGTH_SHORT).show();
            refreshUi();
            return;
        }
        Intent svc = new Intent(this, BotService.class)
                .setAction(BotService.ACTION_START)
                .putExtra(BotService.EXTRA_SIDE, white)
                .putExtra(BotService.EXTRA_TIME, movetimeMs)
                .putExtra(BotService.EXTRA_CONFIRM, confirmMode);
        startService(svc);
        Toast.makeText(this, "Bot started (" + (white ? "White" : "Black")
                + "). Switch to Chess.com.", Toast.LENGTH_SHORT).show();
        refreshUi();
    }

    private void sendServiceAction(String action) {
        Intent i = new Intent(this, BotService.class).setAction(action);
        startService(i);
    }

    private void cycleThinkTime() {
        timeIndex = (timeIndex + 1) % TIME_PRESETS.length;
        movetimeMs = TIME_PRESETS[timeIndex];
        timeBtn.setText("Time: " + movetimeMs + "ms");
        BotLog.updateState(s -> s.movetimeMs = movetimeMs);
        if (BotLog.getState().running) {
            Intent i = new Intent(this, BotService.class)
                    .setAction(BotService.ACTION_SET_TIME)
                    .putExtra(BotService.EXTRA_TIME, movetimeMs);
            startService(i);
        } else {
            BotLog.log(BotLog.Level.INFO, "UI", "Think time set to " + movetimeMs + "ms");
        }
    }

    private void cycleFilter() {
        LogFilter[] vals = LogFilter.values();
        filter = vals[(filter.ordinal() + 1) % vals.length];
        String label = filter == LogFilter.ALL ? "All"
                : filter == LogFilter.MOVES ? "Moves" : "Errors";
        filterBtn.setText(label);
        refreshLogsOnly();
    }

    private void toggleAutoScroll() {
        autoScroll = !autoScroll;
        autoScrollBtn.setBackground(pill(autoScroll ? 0xFF0F766E : 0xFF334155, 6));
        autoScrollBtn.setText(autoScroll ? "Auto" : "Manual");
        if (autoScroll) scrollLogsToBottom();
    }

    private void copyAllLogs() {
        String text = BotLog.formatEntries(filteredEntries());
        if (text.isEmpty()) {
            Toast.makeText(this, "No logs to copy", Toast.LENGTH_SHORT).show();
            return;
        }
        copyToClipboard("ChessBot Logs", text);
    }

    private void copyToClipboard(String label, String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, text));
            Toast.makeText(this, label + " copied", Toast.LENGTH_SHORT).show();
        }
    }

    private void runEngineSelfTest() {
        if (BotLog.getState().running) {
            Toast.makeText(this, "Stop bot before running UCI self-test", Toast.LENGTH_SHORT).show();
            return;
        }
        if (selfTestRunning) return;
        selfTestRunning = true;
        testBtn.setEnabled(false);
        BotLog.log(BotLog.Level.INFO, "TEST", "Running Stockfish self-test on start position...");

        new Thread(() -> {
            Stockfish sf = null;
            try {
                char[][] start = ChessLogic.standardStartBoard();
                ChessLogic.CastlingRights cr = new ChessLogic.CastlingRights();
                String fen = ChessLogic.buildFen(start, true, cr, "-", 0, 1);
                String path = getApplicationInfo().nativeLibraryDir + "/libstockfish.so";
                sf = new Stockfish(path);
                Stockfish.Result res = sf.search(fen, 250L);
                final String ascii = ChessLogic.formatBoard(start);
                BotLog.updateState(s -> {
                    s.boardText = ascii;
                    s.fen = fen;
                    s.lastMove = res.bestMove != null ? res.bestMove : "-";
                    s.engineEval = res.formatScore();
                    s.engineDepth = res.depth;
                    s.engineSelDepth = res.seldepth;
                    s.engineNodes = res.nodes;
                    s.engineTimeMs = res.timeMs;
                    s.enginePv = res.pv == null || res.pv.isEmpty() ? "-" : res.pv;
                    s.engineAlive = !res.engineDead;
                });
                if (res.engineDead) {
                    BotLog.log(BotLog.Level.ERROR, "TEST", "Self-test engine failed: " + res.error);
                } else {
                    BotLog.log(BotLog.Level.ENGINE, "TEST",
                            "Self-test OK: best=" + res.bestMove
                                    + " eval=" + res.formatScore()
                                    + " d" + res.depth + "/" + res.seldepth
                                    + " (" + res.timeMs + "ms)",
                            res.pv.isEmpty() ? null : ("PV: " + res.pv));
                }
            } catch (Exception e) {
                BotLog.log(BotLog.Level.ERROR, "TEST", "Self-test error: " + e.getMessage());
            } finally {
                if (sf != null) sf.close();
                selfTestRunning = false;
                uiHandler.post(() -> {
                    testBtn.setEnabled(true);
                    refreshUi();
                });
            }
        }, "uci-selftest").start();
    }

    private void refreshUi() {
        boolean acc = isAccessibilityOn();
        boolean ov = Settings.canDrawOverlays(this);
        BotLog.State st = BotLog.getState();

        statusBadge.setText(st.botState);
        statusBadge.setBackground(pill(badgeColor(st.botState), 10));

        accBtn.setText("1. Access: " + (acc ? "ON" : "OFF"));
        accBtn.setBackground(pill(acc ? 0xFF14532D : 0xFF7F1D1D, 8));
        ovBtn.setText("2. Overlay: " + (ov ? "ON" : "OFF"));
        ovBtn.setBackground(pill(ov ? 0xFF14532D : 0xFF78350F, 8));

        String sideStr = st.running ? (st.sideWhite ? "White" : "Black") : "Idle";
        String engStr = st.engineAlive ? "Alive" : (st.running ? "Starting/Down" : "Idle");
        infoView.setText(String.format(Locale.US,
                "Status : %s\nSide   : %s  |  Ply: %d  |  Window: %s\nEngine : %s (restarts=%d)  |  Taps: %d (%s)",
                st.statusMessage, sideStr, st.plyCount, st.windowPackage,
                engStr, st.engineRestarts, TapService.count, TapService.last));

        pauseBtn.setEnabled(st.running);
        pauseBtn.setText(st.paused ? "Resume" : "Pause");
        testBtn.setEnabled(!st.running && !selfTestRunning);

        if (confirmCheck.isChecked() != st.confirmBeforeTap && st.running) {
            confirmMode = st.confirmBeforeTap;
            confirmCheck.setChecked(st.confirmBeforeTap);
        }

        boolean showConfirm = st.awaitingConfirmMove != null && !st.awaitingConfirmMove.isEmpty();
        confirmCard.setVisibility(showConfirm ? View.VISIBLE : View.GONE);
        if (showConfirm) {
            confirmText.setText("Confirm move: " + st.awaitingConfirmMove
                    + "  (eval " + st.engineEval + ", d" + st.engineDepth + ")");
        }

        if (!lastBoardText.equals(st.boardText)) {
            lastBoardText = st.boardText;
            boardView.setText(st.boardText);
        }
        String engText = formatEngineCard(st);
        if (!lastEngineText.equals(engText)) {
            lastEngineText = engText;
            engineView.setText(engText);
        }
        if (!lastFenText.equals(st.fen)) {
            lastFenText = st.fen;
            fenView.setText(st.fen);
        }

        refreshLogsOnly();
    }

    private String formatEngineCard(BotLog.State st) {
        StringBuilder sb = new StringBuilder();
        sb.append("Last : ").append(st.lastMove).append('\n');
        sb.append("Pend : ").append(st.pendingMove).append('\n');
        sb.append("Eval : ").append(st.engineEval).append('\n');
        sb.append("Depth: ").append(st.engineDepth).append('/').append(st.engineSelDepth).append('\n');
        sb.append("Nodes: ").append(formatNodes(st.engineNodes)).append('\n');
        sb.append("Time : ").append(st.engineTimeMs).append("ms\n");
        sb.append("PV   : ").append(st.enginePv);
        return sb.toString();
    }

    private static String formatNodes(long n) {
        if (n <= 0) return "0";
        if (n >= 1_000_000L) return String.format(Locale.US, "%.1fM", n / 1_000_000.0);
        if (n >= 1_000L) return String.format(Locale.US, "%.1fk", n / 1_000.0);
        return Long.toString(n);
    }

    private List<BotLog.Entry> filteredEntries() {
        List<BotLog.Entry> all = BotLog.getEntries();
        if (filter == LogFilter.ALL) return all;
        List<BotLog.Entry> out = new ArrayList<>();
        for (BotLog.Entry e : all) {
            if (filter == LogFilter.ERRORS) {
                if (e.level == BotLog.Level.WARN || e.level == BotLog.Level.ERROR) out.add(e);
            } else {
                if (e.level == BotLog.Level.MOVE || e.level == BotLog.Level.ENGINE
                        || e.level == BotLog.Level.WARN || e.level == BotLog.Level.ERROR) {
                    out.add(e);
                }
            }
        }
        return out;
    }

    private void refreshLogsOnly() {
        List<BotLog.Entry> entries = filteredEntries();
        long tailSeq = entries.isEmpty() ? 0L : entries.get(entries.size() - 1).seq;
        if (tailSeq == lastRenderedSeq && entries.size() == lastRenderedCount
                && filter == lastRenderedFilter) {
            return;
        }
        lastRenderedSeq = tailSeq;
        lastRenderedCount = entries.size();
        lastRenderedFilter = filter;

        logHeader.setText("Console Log (" + entries.size() + ")");
        if (entries.isEmpty()) {
            logView.setText("(no matching log events)");
            return;
        }
        SpannableStringBuilder ssb = new SpannableStringBuilder();
        for (int i = 0; i < entries.size(); i++) {
            BotLog.Entry e = entries.get(i);
            if (i > 0) ssb.append('\n');
            int lineStart = ssb.length();
            ssb.append(e.formatLine());
            ssb.setSpan(new ForegroundColorSpan(levelColor(e.level)),
                    lineStart, ssb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        logView.setText(ssb);
        if (autoScroll) scrollLogsToBottom();
    }

    private void scrollLogsToBottom() {
        logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
    }

    private static int levelColor(BotLog.Level level) {
        switch (level) {
            case ERROR: return 0xFFF87171;
            case WARN: return 0xFFFBBF24;
            case MOVE: return 0xFF34D399;
            case ENGINE: return 0xFF60A5FA;
            case BOARD: return 0xFFE2E8F0;
            case INFO:
            default: return 0xFF94A3B8;
        }
    }

    private static int badgeColor(String state) {
        if ("THINKING".equals(state) || "TAPPING".equals(state)) return 0xFF1D4ED8;
        if ("AWAITING_CONFIRM".equals(state)) return 0xFF15803D;
        if ("PAUSED".equals(state)) return 0xFF92400E;
        if ("RECOVERING".equals(state) || "NO_ACCESSIBILITY".equals(state)) return 0xFFB45309;
        if ("ERROR".equals(state)) return 0xFF991B1B;
        if ("GAME_OVER".equals(state)) return 0xFF6D28D9;
        if ("WAITING_OPPONENT".equals(state) || "CONFIRMING_MOVE".equals(state)) return 0xFF0F766E;
        return 0xFF334155;
    }

    private boolean isAccessibilityOn() {
        if (TapService.ready()) return true;
        ComponentName cn = new ComponentName(this, TapService.class);
        String enabled = Settings.Secure.getString(getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (enabled == null || enabled.isEmpty()) return false;
        String flat = cn.flattenToString();
        String shortFlat = cn.flattenToShortString();
        for (String s : enabled.split(":")) {
            if (s.equalsIgnoreCase(flat) || s.equalsIgnoreCase(shortFlat)) return true;
        }
        return false;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private LinearLayout card() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(pill(0xFF111827, 10));
        int p = dp(12);
        l.setPadding(p, p, p, p);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(10), 0, 0);
        l.setLayoutParams(lp);
        return l;
    }

    private LinearLayout rowLayout(int topMarginPx) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, topMarginPx, 0, 0);
        row.setLayoutParams(lp);
        return row;
    }

    private TextView sectionTitle(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(13);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(0xFFF1F5F9);
        return tv;
    }

    private Button actionBtn(String text, int bgColor, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(12);
        b.setTextColor(0xFFFFFFFF);
        b.setBackground(pill(bgColor, 8));
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(dp(8), dp(9), dp(8), dp(9));
        b.setOnClickListener(l);
        return b;
    }

    private Button smallBtn(String text, int bgColor, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(11);
        b.setTextColor(0xFFFFFFFF);
        b.setBackground(pill(bgColor, 6));
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(dp(10), dp(6), dp(10), dp(6));
        b.setOnClickListener(l);
        return b;
    }

    private LinearLayout.LayoutParams weightedLp(float weight, int rightMarginPx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        lp.setMargins(0, 0, rightMarginPx, 0);
        return lp;
    }

    private LinearLayout.LayoutParams wrapMargin(int rightMarginPx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, rightMarginPx, 0);
        return lp;
    }

    private static GradientDrawable pill(int color, int radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(color);
        gd.setCornerRadius(radiusDp * 2f);
        return gd;
    }
}
