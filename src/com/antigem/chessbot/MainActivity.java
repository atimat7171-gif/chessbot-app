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
    private Button testBtn;
    private CheckBox confirmCheck;

    private LinearLayout confirmCard;
    private TextView confirmText;

    private BoardView boardView;
    private TextView engineView;
    private TextView fenView;

    private TextView logHeader;
    private Button filterBtn;
    private Button autoScrollBtn;
    private ScrollView logScroll;
    private TextView logView;

    private static final int INK = 0xFF0C1519, PANEL = 0xFF152328, SURFACE = 0xFF263A40;
    private static final int MINT = 0xFF8EE7C9, WHITE = 0xFFF3F7F4, MUTED = 0xFFA8BEC1;
    private final Button[] tabs = new Button[3];
    private final LinearLayout[] pages = new LinearLayout[3];
    private final Button[] times = new Button[TIME_PRESETS.length];
    private final Button[] styles = new Button[2];
    private ScrollView pageScroll;
    private TextView styleHint, choiceView, boardLabel;
    private android.content.SharedPreferences prefs;
    private boolean human, lastOrientation;
    private String highlighted = "";
    private int tab;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        BotLog.setUiDispatcher(uiHandler::post);
        prefs = getSharedPreferences(HumanPlay.PREFS, MODE_PRIVATE);
        human = prefs.getBoolean(HumanPlay.ENABLED, true);
        confirmMode = prefs.getBoolean("confirm", false);
        timeIndex = prefs.getInt("time", 1);
        if (timeIndex < 0 || timeIndex >= times.length) timeIndex = 1;
        movetimeMs = TIME_PRESETS[timeIndex];

        LinearLayout shell = column();
        shell.setBackgroundColor(INK);
        shell.setPadding(dp(16), dp(12), dp(16), 0);
        LinearLayout header = rowLayout(0);
        header.setGravity(Gravity.CENTER_VERTICAL);
        android.widget.ImageView mark = new android.widget.ImageView(this);
        mark.setImageResource(R.drawable.knight);
        header.addView(mark, dp(40), dp(40));
        LinearLayout brand = column();
        brand.setPadding(dp(10), 0, dp(6), 0);
        TextView name = label("ChessBot", 21, WHITE);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        brand.addView(name);
        TextView sub = label("STOCKFISH 19", 10, MINT);
        sub.setLetterSpacing(0.14f);
        brand.addView(sub);
        header.addView(brand, weightedLp(1f, 0));
        statusBadge = label("", 11, WHITE);
        statusBadge.setGravity(Gravity.CENTER);
        statusBadge.setPadding(dp(10), dp(6), dp(10), dp(6));
        statusBadge.setMaxWidth(dp(146));
        header.addView(statusBadge);
        shell.addView(header);

        LinearLayout navigation = rowLayout(dp(14));
        navigation.setBackground(pill(PANEL, 14));
        navigation.setPadding(dp(4), dp(4), dp(4), dp(4));
        String[] labels = {"Play", "Board", "Log"};
        for (int i = 0; i < pages.length; i++) {
            final int idx = i;
            tabs[i] = actionBtn(labels[i], PANEL, v -> showTab(idx));
            navigation.addView(tabs[i], weightedLp(1, 0));
            pages[i] = column();
        }
        shell.addView(navigation);
        pageScroll = new ScrollView(this);
        pageScroll.setVerticalScrollBarEnabled(false);
        LinearLayout content = column();
        content.setPadding(0, 0, 0, dp(22));
        pageScroll.addView(content);
        shell.addView(pageScroll, new LinearLayout.LayoutParams(-1, 0, 1));

        confirmCard = card();
        confirmCard.setBackground(pill(0xFF18453D, 16));
        confirmCard.setVisibility(View.GONE);
        confirmText = label("", 14, WHITE);
        confirmCard.addView(confirmText);
        LinearLayout buttons = rowLayout(dp(8));
        buttons.addView(actionBtn("Confirm & Tap", MINT,
                v -> sendServiceAction(BotService.ACTION_CONFIRM_MOVE)), weightedLp(1.3f, dp(6)));
        buttons.addView(actionBtn("Skip", SURFACE,
                v -> sendServiceAction(BotService.ACTION_SKIP_MOVE)), weightedLp(1, 0));
        confirmCard.addView(buttons);
        content.addView(confirmCard);
        for (LinearLayout page : pages) content.addView(page);
        buildPlay(pages[0]);
        buildBoard(pages[1]);
        buildLogs(pages[2]);
        setContentView(shell);
        showTab(saved != null ? saved.getInt("tab") : getIntent().getBooleanExtra("logs", false) ? 2 : 0);

        if (BotLog.getEntries().isEmpty()) BotLog.log(BotLog.Level.INFO, "UI", "ChessBot ready");
    }

    private void buildPlay(LinearLayout root) {
        LinearLayout setup = card();
        setup.addView(sectionTitle("Playing style"));
        LinearLayout styleRow = rowLayout(dp(10));
        styles[0] = actionBtn("Human Play", SURFACE, v -> selectStyle(true));
        styles[1] = actionBtn("Engine", SURFACE, v -> selectStyle(false));
        styleRow.addView(styles[0], weightedLp(1, dp(6)));
        styleRow.addView(styles[1], weightedLp(1, 0));
        setup.addView(styleRow);
        styleHint = label("", 13, MUTED);
        styleHint.setPadding(0, dp(9), 0, dp(16));
        setup.addView(styleHint);
        renderStyle();
        setup.addView(sectionTitle("Think time"));
        LinearLayout speed = rowLayout(dp(10));
        String[] duration = {"0.3 s", "0.7 s", "1.5 s", "3 s"};
        for (int i = 0; i < times.length; i++) {
            final int index = i;
            times[i] = actionBtn(duration[i], SURFACE, v -> selectTime(index));
            speed.addView(times[i], weightedLp(1f, i == 3 ? 0 : dp(5)));
        }
        highlight(times, timeIndex, SURFACE);
        setup.addView(speed);

        confirmCheck = new CheckBox(this);
        confirmCheck.setText("Confirm before each move");
        confirmCheck.setTextSize(14);
        confirmCheck.setTextColor(WHITE);
        confirmCheck.setChecked(confirmMode);
        confirmCheck.setMinHeight(dp(46));
        confirmCheck.setOnCheckedChangeListener((btn, checked) -> {
            confirmMode = checked;
            prefs.edit().putBoolean("confirm", checked).apply();
            BotLog.updateState(s -> s.confirmBeforeTap = checked);
            if (BotLog.getState().running) {
                startService(new Intent(this, BotService.class).setAction(BotService.ACTION_SET_CONFIRM)
                        .putExtra(BotService.EXTRA_CONFIRM, checked));
            }
        });
        setup.addView(confirmCheck);
        root.addView(setup);

        LinearLayout session = card();
        session.addView(sectionTitle("Session"));
        infoView = label("", 13, MUTED);
        infoView.setPadding(0, dp(6), 0, 0);
        session.addView(infoView);
        choiceView = label("", 13, MINT);
        choiceView.setPadding(0, dp(6), 0, 0);
        session.addView(choiceView);
        LinearLayout side = rowLayout(dp(12));
        side.addView(actionBtn("Play White", WHITE, v -> startBot(true)), weightedLp(1, dp(6)));
        side.addView(actionBtn("Play Black", INK, v -> startBot(false)), weightedLp(1, 0));
        session.addView(side);
        LinearLayout actions = rowLayout(dp(7));
        pauseBtn = actionBtn("Pause", SURFACE, v -> sendServiceAction(BotService.ACTION_TOGGLE_PAUSE));
        actions.addView(pauseBtn, weightedLp(1, dp(6)));
        actions.addView(actionBtn("Resync", SURFACE, v -> sendServiceAction(BotService.ACTION_RESYNC)),
                weightedLp(1, dp(6)));
        actions.addView(actionBtn("Stop", 0xFF763344, v -> sendServiceAction(BotService.ACTION_STOP)),
                weightedLp(1, 0));
        session.addView(actions);
        root.addView(session);

        LinearLayout permissions = card();
        permissions.addView(sectionTitle("Permissions"));
        LinearLayout row = rowLayout(dp(10));
        accBtn = actionBtn("Access", SURFACE, v ->
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        ovBtn = actionBtn("Overlay", SURFACE, v ->
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName()))));
        row.addView(accBtn, weightedLp(1, dp(6)));
        row.addView(ovBtn, weightedLp(1, 0));
        permissions.addView(row);
        root.addView(permissions);
        TextView note = label("For practice against bots. Use Board → Test UCI to try the selected style locally.", 12, MUTED);
        note.setPadding(dp(4), dp(12), dp(4), 0);
        root.addView(note);
    }

    private void buildBoard(LinearLayout root) {
        LinearLayout stateCard = card();
        LinearLayout bar = rowLayout(0);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        boardLabel = sectionTitle("Board");
        bar.addView(boardLabel, weightedLp(1, dp(4)));
        testBtn = actionBtn("Test UCI", MINT, v -> runEngineSelfTest());
        bar.addView(testBtn);
        stateCard.addView(bar);
        boardView = new BoardView(this);
        boardView.setOnLongClickListener(v -> {
            copyToClipboard("Board", BotLog.getState().boardText);
            return true;
        });
        LinearLayout field = rowLayout(dp(12));
        field.addView(boardView, new LinearLayout.LayoutParams(-1, -2));
        stateCard.addView(field);
        engineView = label("", 13, MINT);
        engineView.setTypeface(Typeface.MONOSPACE);
        engineView.setPadding(0, dp(12), 0, 0);
        engineView.setTextIsSelectable(true);
        stateCard.addView(engineView);
        LinearLayout fenRow = rowLayout(dp(8));
        fenRow.setGravity(Gravity.CENTER_VERTICAL);
        HorizontalScrollView fenScroll = new HorizontalScrollView(this);
        fenScroll.setBackground(pill(INK, 8));
        fenScroll.setPadding(dp(8), dp(6), dp(8), dp(6));
        fenView = new TextView(this);
        fenView.setTypeface(Typeface.MONOSPACE);
        fenView.setTextSize(11);
        fenView.setTextColor(0xFFFDE68A);
        fenView.setSingleLine(true);
        fenView.setTextIsSelectable(true);
        fenScroll.addView(fenView);
        fenRow.addView(fenScroll, weightedLp(1f, dp(6)));

        Button copyFenBtn = smallBtn("Copy FEN", SURFACE, v -> {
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

    }

    private void buildLogs(LinearLayout root) {
        LinearLayout logCard = card();
        LinearLayout logBar = new LinearLayout(this);
        logBar.setOrientation(LinearLayout.HORIZONTAL);
        logBar.setGravity(Gravity.CENTER_VERTICAL);

        logHeader = sectionTitle("Console Log");
        logCard.addView(logHeader);
        logBar.setPadding(0, dp(10), 0, 0);

        filterBtn = smallBtn("All", SURFACE, v -> cycleFilter());
        autoScrollBtn = smallBtn("Auto", 0xFF0F766E, v -> toggleAutoScroll());
        Button copyLogsBtn = smallBtn("Copy", SURFACE, v -> copyAllLogs());
        Button clearLogsBtn = smallBtn("Clear", 0xFF7F1D1D, v -> BotLog.clearLogs());

        logBar.addView(filterBtn, weightedLp(1f, dp(4)));
        logBar.addView(autoScrollBtn, weightedLp(1f, dp(4)));
        logBar.addView(copyLogsBtn, weightedLp(1f, dp(4)));
        logBar.addView(clearLogsBtn, weightedLp(1f, 0));
        logCard.addView(logBar);

        logScroll = new ScrollView(this);
        logScroll.setBackground(pill(INK, 8));
        LinearLayout.LayoutParams logScrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(dp(260), getResources().getDisplayMetrics().heightPixels - dp(315)));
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

    }

    @Override protected void onSaveInstanceState(Bundle out) {
        out.putInt("tab", tab);
        super.onSaveInstanceState(out);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent.getBooleanExtra("logs", false)) showTab(2);
    }

    private void showTab(int index) {
        tab = index;
        for (int i = 0; i < pages.length; i++) pages[i].setVisibility(i == tab ? View.VISIBLE : View.GONE);
        highlight(tabs, tab, PANEL);
        pageScroll.scrollTo(0, 0);
        if (tab == 2 && autoScroll) scrollLogsToBottom();
    }

    private void selectStyle(boolean enabled) {
        human = enabled;
        prefs.edit().putBoolean(HumanPlay.ENABLED, human).apply();
        renderStyle();
        BotLog.log(BotLog.Level.INFO, "UI", (human ? "Human Play" : "Engine") + " from next search");
    }

    private void renderStyle() {
        highlight(styles, human ? 0 : 1, SURFACE);
        styleHint.setText(human
                ? "Strong play with varied openings and occasional small mistakes. Compares up to four lines."
                : "Stockfish searches one line and always plays its top choice.");
    }

    private void highlight(Button[] buttons, int index, int base) {
        for (int i = 0; i < buttons.length; i++) {
            boolean selected = i == index;
            buttons[i].setSelected(selected);
            buttons[i].setTextColor(selected ? INK : WHITE);
            buttons[i].setBackground(pill(selected ? MINT : base, 10));
        }
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private TextView label(String text, float size, int color) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color);
        return view;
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
        if (selfTestRunning) {
            Toast.makeText(this, "Wait for the engine test to finish", Toast.LENGTH_SHORT).show();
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
        if (!BotLog.getState().running) {
            Toast.makeText(this, "No active session", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent i = new Intent(this, BotService.class).setAction(action);
        startService(i);
    }

    private void selectTime(int index) {
        timeIndex = index;
        prefs.edit().putInt("time", timeIndex).apply();
        movetimeMs = TIME_PRESETS[timeIndex];
        highlight(times, timeIndex, SURFACE);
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
        autoScrollBtn.setBackground(pill(autoScroll ? 0xFF0F766E : SURFACE, 6));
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

        final boolean testHuman = human;
        final long testTime = movetimeMs;
        testBtn.setText("Testing…");
        new Thread(() -> {
            Stockfish sf = null;
            try {
                char[][] start = ChessLogic.standardStartBoard();
                ChessLogic.CastlingRights cr = new ChessLogic.CastlingRights();
                String fen = ChessLogic.buildFen(start, true, cr, "-", 0, 1);
                String path = getApplicationInfo().nativeLibraryDir + "/libstockfish.so";
                sf = new Stockfish(path);
                HumanPlay.Decision d = HumanPlay.search(sf, fen, testTime, start, true, testHuman);
                Stockfish.Result res = d.move;
                if (res.engineDead || !ChessLogic.canOriginateMove(start, res.bestMove, true)) {
                    throw new IllegalStateException(res.error != null ? res.error : "Missing legal opening");
                }
                final String ascii = ChessLogic.formatBoard(start);
                BotLog.updateState(s -> {
                    s.boardText = ascii;
                    s.sideWhite = true;
                    s.choice = res.bestMove + "  ·  " + d.description;
                    s.statusMessage = "Local test complete";
                    s.fen = fen;
                    s.lastMove = res.bestMove != null ? res.bestMove : "-";
                    s.engineEval = res.formatScore();
                    s.engineDepth = res.depth;
                    s.engineSelDepth = res.seldepth;
                    s.engineNodes = res.nodes;
                    s.engineTimeMs = res.timeMs;
                    s.enginePv = res.pv == null || res.pv.isEmpty() ? "-" : res.pv;
                    s.engineAlive = false;
                });
                BotLog.log(BotLog.Level.ENGINE, "TEST",
                        "Self-test OK: " + d.description + " | move=" + res.bestMove
                                + " eval=" + res.formatScore() + " d" + res.depth + "/" + res.seldepth
                                + " (" + res.timeMs + "ms)", "PV: " + res.pv);
            } catch (Exception e) {
                uiHandler.post(() -> Toast.makeText(this, "Test failed. See Log.", Toast.LENGTH_SHORT).show());
                BotLog.log(BotLog.Level.ERROR, "TEST", "Self-test error: " + e.getMessage());
            } finally {
                if (sf != null) sf.close();
                selfTestRunning = false;
                uiHandler.post(() -> {
                    testBtn.setText("Test UCI");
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

        String status = st.botState.replace('_', ' ').toLowerCase(Locale.US);
        statusBadge.setText(Character.toUpperCase(status.charAt(0)) + status.substring(1));
        statusBadge.setBackground(pill(badgeColor(st.botState), 10));

        accBtn.setText(acc ? "Access on" : "Enable access");
        accBtn.setBackground(pill(acc ? 0xFF21594E : SURFACE, 10));
        ovBtn.setText(ov ? "Overlay on" : "Enable overlay");
        ovBtn.setBackground(pill(ov ? 0xFF21594E : SURFACE, 10));
        infoView.setText(st.running ? (st.sideWhite ? "White" : "Black") + "  ·  "
                + st.plyCount + " ply  ·  " + st.statusMessage
                : st.choice.isEmpty() ? "Choose a side to start." : st.statusMessage);
        choiceView.setText(st.choice);
        choiceView.setVisibility(st.choice.isEmpty() ? View.GONE : View.VISIBLE);

        pauseBtn.setEnabled(st.running);
        pauseBtn.setText(st.paused ? "Resume" : "Pause");
        testBtn.setEnabled(!st.running && !selfTestRunning);

        if (confirmCheck.isChecked() != st.confirmBeforeTap && st.running) {
            confirmMode = st.confirmBeforeTap;
            confirmCheck.setChecked(st.confirmBeforeTap);
        }

        boolean showConfirm = st.awaitingConfirmMove != null && !st.awaitingConfirmMove.isEmpty();
        if (showConfirm && confirmCard.getVisibility() != View.VISIBLE) pageScroll.scrollTo(0, 0);
        confirmCard.setVisibility(showConfirm ? View.VISIBLE : View.GONE);
        if (showConfirm) {
            confirmText.setText("Confirm move: " + st.awaitingConfirmMove
                    + "  (eval " + st.engineEval + ", d" + st.engineDepth + ")");
        }

        boardLabel.setText("-".equals(st.fen) ? "No position yet" : st.running ? "Live board" : "Last position");
        if (!lastBoardText.equals(st.boardText) || !lastFenText.equals(st.fen)
                || lastOrientation != st.sideWhite || !highlighted.equals(st.lastMove)) {
            lastBoardText = st.boardText;
            lastOrientation = st.sideWhite;
            highlighted = st.lastMove;
            boolean hasBoard = !"-".equals(st.fen);
            boardView.setVisibility(hasBoard ? View.VISIBLE : View.GONE);
            if (hasBoard) boardView.setPosition(st.fen, st.sideWhite, st.lastMove, st.boardText);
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
        if (!st.choice.isEmpty()) sb.append(st.choice).append("\n\n");
        sb.append("Last : ").append(st.lastMove).append('\n');
        sb.append("Pend : ").append(st.pendingMove).append('\n');
        sb.append("Eval : ").append(st.engineEval).append('\n');
        sb.append("Depth: ").append(st.engineDepth).append('/').append(st.engineSelDepth).append('\n');
        sb.append("Nodes: ").append(formatNodes(st.engineNodes)).append('\n');
        sb.append("Time : ").append(st.engineTimeMs).append("ms\n");
        sb.append("PV   : ").append(st.enginePv);
        if (st.running) {
            sb.append("\nApp  : ").append(st.windowPackage)
              .append("\nTaps : ").append(TapService.count).append(" (").append(TapService.last).append(")")
              .append("\nEngine: ").append(st.engineAlive ? "Ready" : "Offline")
              .append(" · ").append(st.engineRestarts).append(" restarts");
        }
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
        return SURFACE;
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
        l.setBackground(pill(PANEL, 18));
        int p = dp(15);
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
        tv.setTextSize(16);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(0xFFF1F5F9);
        return tv;
    }

    private Button actionBtn(String text, int bgColor, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setTextColor(bgColor == WHITE || bgColor == MINT ? INK : WHITE);
        b.setBackground(pill(bgColor, 10));
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(dp(44));
        b.setMinimumHeight(dp(44));
        b.setPadding(dp(4), dp(7), dp(4), dp(7));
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
        b.setPadding(dp(3), dp(10), dp(3), dp(10));
        b.setOnClickListener(l);
        return b;
    }

    private LinearLayout.LayoutParams weightedLp(float weight, int rightMarginPx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        lp.setMargins(0, 0, rightMarginPx, 0);
        return lp;
    }

    private GradientDrawable pill(int color, int radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(color);
        gd.setCornerRadius(dp(radiusDp));
        return gd;
    }
}
