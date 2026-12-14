package com.antigem.chessbot;

import android.app.Service;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;

/**
 * Plays a Chess.com game by reading the board from the accessibility tree and
 * asking the bundled Stockfish for a move. No screen capture is involved.
 */
public class BotService extends Service {
    public static final String ACTION_START = "start";
    public static final String ACTION_STOP = "stop";
    public static final String ACTION_PAUSE = "pause";
    public static final String ACTION_RESUME = "resume";
    public static final String ACTION_TOGGLE_PAUSE = "toggle_pause";
    public static final String ACTION_CONFIRM_MOVE = "confirm_move";
    public static final String ACTION_SKIP_MOVE = "skip_move";
    public static final String ACTION_RESYNC = "resync";
    public static final String ACTION_SET_CONFIRM = "set_confirm";
    public static final String ACTION_SET_TIME = "set_time";

    public static final String EXTRA_SIDE = "side";
    public static final String EXTRA_TIME = "time";
    public static final String EXTRA_CONFIRM = "confirm";

    private static final long LOOP_INTERVAL_MS = 300L;
    private static final long SETTLE_DELAY_MS = 160L;
    private static final long CONFIRM_TIMEOUT_MS = 2200L;
    private static final int MAX_RETRIES = 2;
    private static final int MAX_ENGINE_RESTARTS = 3;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private HandlerThread thread;
    private Handler handler;
    private volatile boolean running;

    private Stockfish engine;
    private int consecutiveEngineFailures;
    private int engineRestarts;

    private volatile boolean myColorWhite = true;
    private volatile long movetime = 700L;
    private volatile boolean confirmBeforeTap;
    private volatile boolean paused;

    private char[][] stable;
    private char[][] expectedBoard;
    private char[][] pendingCandidate;
    private long candidateSeenAt;

    private String pendingMove;
    private long pendingAt;
    private int retries;
    private long nextPlanAt;
    private boolean myTurn = true;

    private String awaitingConfirmMove;
    private boolean confirmArmed;
    private Stockfish.Result lastEngineResult;
    private String lastMove = "-";

    private final ChessLogic.CastlingRights castling = new ChessLogic.CastlingRights();
    private String epSquare = "-";
    private int plyCount;
    private long debugAt;
    private String lastStatusKey = "";

    private WindowManager wm;
    private WindowManager.LayoutParams overlayLp;
    private LinearLayout overlay;
    private TextView overlayTitle;
    private TextView overlayInfo;
    private Button btnPause;
    private Button btnConfirm;
    private Button btnSkip;
    private Button btnSync;

    private final Runnable tickRunnable = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            long t0 = SystemClock.elapsedRealtime();
            long nextDelay = LOOP_INTERVAL_MS;
            try {
                nextDelay = step();
            } catch (Exception e) {
                BotLog.log(BotLog.Level.ERROR, "BOT",
                        "Loop error: " + e.getClass().getSimpleName() + ": " + e.getMessage());
                setStatus("ERROR", "error: " + e.getClass().getSimpleName());
            }
            if (!running || handler == null) return;
            long spent = SystemClock.elapsedRealtime() - t0;
            long wait = Math.max(80L, nextDelay - spent);
            handler.postDelayed(this, wait);
        }
    };

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        BotLog.setUiDispatcher(mainHandler::post);
        File dir = getExternalFilesDir(null);
        if (dir != null) {
            BotLog.setLogFile(new File(dir, "chessbot.log"));
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            BotLog.log(BotLog.Level.INFO, "BOT", "Stop requested");
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_SET_CONFIRM.equals(action) && intent != null) {
            boolean c = intent.getBooleanExtra(EXTRA_CONFIRM, false);
            confirmBeforeTap = c;
            BotLog.updateState(s -> s.confirmBeforeTap = c);
            BotLog.log(BotLog.Level.INFO, "BOT", "Confirm before tap: " + (c ? "ON" : "OFF"));
            if (!c && handler != null && running) {
                handler.post(() -> {
                    if (awaitingConfirmMove != null) confirmArmed = true;
                });
            }
            return START_NOT_STICKY;
        }
        if (ACTION_SET_TIME.equals(action) && intent != null) {
            long t = intent.getLongExtra(EXTRA_TIME, 700L);
            movetime = Math.max(100L, t);
            BotLog.updateState(s -> s.movetimeMs = movetime);
            BotLog.log(BotLog.Level.INFO, "BOT", "Think time set to " + movetime + "ms");
            return START_NOT_STICKY;
        }

        if (!running) {
            if (intent != null) {
                myColorWhite = intent.getBooleanExtra(EXTRA_SIDE, true);
                movetime = Math.max(100L, intent.getLongExtra(EXTRA_TIME, 700L));
                if (intent.hasExtra(EXTRA_CONFIRM)) {
                    confirmBeforeTap = intent.getBooleanExtra(EXTRA_CONFIRM, false);
                }
            }
            startBotSession();
            // The selected side and current position live only in memory. Do not
            // let Android recreate this service with a null intent and default to
            // playing White after process death.
            return START_NOT_STICKY;
        }

        // Service already running: route runtime control actions to the bot thread.
        if (ACTION_START.equals(action) && intent != null) {
            final boolean newSide = intent.getBooleanExtra(EXTRA_SIDE, myColorWhite);
            final long newTime = Math.max(100L, intent.getLongExtra(EXTRA_TIME, movetime));
            final boolean hasConfirm = intent.hasExtra(EXTRA_CONFIRM);
            final boolean newConfirm = hasConfirm && intent.getBooleanExtra(EXTRA_CONFIRM, confirmBeforeTap);
            postToBot(() -> {
                boolean sideChanged = (newSide != myColorWhite);
                myColorWhite = newSide;
                movetime = newTime;
                if (hasConfirm) confirmBeforeTap = newConfirm;
                paused = false;
                resetTurnTracking();
                if (stable == null) {
                    myTurn = true;
                } else if (ChessLogic.isStandardStart(stable)) {
                    myTurn = myColorWhite;
                } else {
                    myTurn = !ChessLogic.inCheck(stable, !myColorWhite);
                }
                BotLog.log(BotLog.Level.INFO, "BOT",
                        (sideChanged ? "Switched side to " : "Re-armed as ")
                                + sideName() + " (" + movetime + "ms)");
                updatePublishedBoardState();
            });
        } else if (ACTION_PAUSE.equals(action)) {
            postToBot(() -> setPaused(true));
        } else if (ACTION_RESUME.equals(action)) {
            postToBot(() -> setPaused(false));
        } else if (ACTION_TOGGLE_PAUSE.equals(action)) {
            postToBot(() -> setPaused(!paused));
        } else if (ACTION_CONFIRM_MOVE.equals(action)) {
            postToBot(this::handleConfirmAction);
        } else if (ACTION_SKIP_MOVE.equals(action)) {
            postToBot(this::handleSkipAction);
        } else if (ACTION_RESYNC.equals(action)) {
            postToBot(this::handleResyncAction);
        }
        return START_NOT_STICKY;
    }

    private void startBotSession() {
        paused = false;
        consecutiveEngineFailures = 0;
        engineRestarts = 0;
        resetTurnTracking();
        stable = null;
        lastMove = "-";
        lastEngineResult = null;
        plyCount = 0;
        castling.reset();
        epSquare = "-";
        lastStatusKey = "";

        thread = new HandlerThread("bot");
        thread.start();
        handler = new Handler(thread.getLooper());
        running = true;

        BotLog.updateState(s -> {
            s.running = true;
            s.paused = false;
            s.sideWhite = myColorWhite;
            s.movetimeMs = movetime;
            s.confirmBeforeTap = confirmBeforeTap;
            s.botState = "STARTING";
            s.statusMessage = "Starting Stockfish...";
            s.awaitingConfirmMove = "";
            s.pendingMove = "-";
            s.lastMove = "-";
            s.choice = "";
            s.engineEval = s.enginePv = s.fen = "-";
            s.engineDepth = s.engineSelDepth = 0;
            s.engineNodes = s.engineTimeMs = 0;
            s.boardText = "(no board captured yet)";
            s.engineAlive = false;
            s.engineRestarts = 0;
        });
        BotLog.log(BotLog.Level.INFO, "BOT",
                "Started as " + sideName() + " (movetime=" + movetime + "ms, confirm="
                        + (confirmBeforeTap ? "ON" : "OFF") + ")");

        showOverlay();
        handler.post(() -> {
            ensureEngine();
            if (running) handler.post(tickRunnable);
        });
    }

    private void postToBot(Runnable r) {
        if (handler != null && running) handler.post(r);
    }

    private void resetTurnTracking() {
        pendingMove = null;
        expectedBoard = null;
        pendingCandidate = null;
        awaitingConfirmMove = null;
        confirmArmed = false;
        retries = 0;
        nextPlanAt = 0;
    }

    private void setPaused(boolean p) {
        paused = p;
        BotLog.updateState(s -> s.paused = p);
        if (p) {
            BotLog.log(BotLog.Level.INFO, "BOT", "Bot paused by user");
            setStatus("PAUSED", "Paused (board monitor active)");
        } else {
            BotLog.log(BotLog.Level.INFO, "BOT", "Bot resumed");
            nextPlanAt = 0;
            setStatus("RESUMED", "Resumed as " + sideName());
        }
    }

    private void handleConfirmAction() {
        if (awaitingConfirmMove == null) {
            BotLog.log(BotLog.Level.INFO, "MOVE", "No move awaiting confirmation");
            return;
        }
        confirmArmed = true;
        BotLog.log(BotLog.Level.MOVE, "MOVE", "User approved move " + awaitingConfirmMove);
        TapService.Snapshot snap = TapService.inspectBoard();
        if (!snap.isComplete()) {
            setStatus("AWAITING_CONFIRM", "Switch to Chess.com to play " + awaitingConfirmMove);
            return;
        }
        if (stable != null && !ChessLogic.same(snap.board, stable)) {
            BotLog.log(BotLog.Level.WARN, "MOVE",
                    "Board changed before confirming " + awaitingConfirmMove + "; cancelling");
            awaitingConfirmMove = null;
            confirmArmed = false;
            BotLog.updateState(s -> s.awaitingConfirmMove = "");
            return;
        }
        String mv = awaitingConfirmMove;
        awaitingConfirmMove = null;
        confirmArmed = false;
        BotLog.updateState(s -> s.awaitingConfirmMove = "");
        dispatchPlannedMove(mv);
    }

    private void handleSkipAction() {
        if (awaitingConfirmMove != null) {
            BotLog.log(BotLog.Level.WARN, "MOVE", "Skipped proposed move " + awaitingConfirmMove);
            awaitingConfirmMove = null;
            confirmArmed = false;
            myTurn = false;
            BotLog.updateState(s -> s.awaitingConfirmMove = "");
            setStatus("WAITING_OPPONENT", "Move skipped; waiting for board change");
        }
    }

    private void handleResyncAction() {
        resetTurnTracking();
        paused = false;
        BotLog.updateState(s -> {
            s.paused = false;
            s.awaitingConfirmMove = "";
            s.pendingMove = "-";
        });
        TapService.Snapshot snap = TapService.inspectBoard();
        if (!snap.isComplete()) {
            myTurn = true;
            BotLog.log(BotLog.Level.WARN, "BOT",
                    "Resync: board not visible (" + snap.errorReason + "); armed for next board");
            setStatus("NO_BOARD", "Resynced; open Chess.com (" + snap.errorReason + ")");
            return;
        }
        String why = ChessLogic.sanity(snap.board);
        if (why != null) {
            BotLog.log(BotLog.Level.WARN, "BOT", "Resync: board unclear (" + why + ")");
            setStatus("BOARD_UNCLEAR", "Board unclear: " + why);
            return;
        }
        stable = ChessLogic.copy(snap.board);
        castling.observeBoard(stable);
        epSquare = "-";
        if (ChessLogic.isStandardStart(stable) && !myColorWhite) {
            myTurn = false;
            BotLog.log(BotLog.Level.INFO, "BOT",
                    "Resynced at start position as Black; waiting for White");
            setStatus("WAITING_OPPONENT", "Resynced; waiting for White's move");
        } else if (ChessLogic.inCheck(stable, !myColorWhite)) {
            myTurn = false;
            BotLog.log(BotLog.Level.WARN, "BOT",
                    "Resynced: opponent king is in check; waiting for opponent");
            setStatus("WAITING_OPPONENT", "Opponent in check; waiting for opponent");
        } else {
            myTurn = true;
            BotLog.log(BotLog.Level.INFO, "BOT",
                    "Resynced board; ready to play as " + sideName());
            setStatus("READY", "Resynced; planning move");
        }
        updatePublishedBoardState();
    }

    private boolean ensureEngine() {
        if (engine != null && engine.isAlive()) return true;
        if (engine != null) {
            engine.close();
            engine = null;
        }
        if (consecutiveEngineFailures >= MAX_ENGINE_RESTARTS) {
            paused = true;
            BotLog.updateState(s -> {
                s.engineAlive = false;
                s.paused = true;
            });
            setStatus("ERROR", "Stockfish failed repeatedly; paused");
            return false;
        }
        try {
            String path = getApplicationInfo().nativeLibraryDir + "/libstockfish.so";
            engine = new Stockfish(path);
            consecutiveEngineFailures = 0;
            final int restarts = engineRestarts;
            BotLog.updateState(s -> {
                s.engineAlive = true;
                s.engineRestarts = restarts;
            });
            BotLog.log(BotLog.Level.ENGINE, "UCI",
                    restarts == 0
                            ? "Stockfish 19 ready (Threads=2, Hash=64)"
                            : "Stockfish restarted (attempt #" + restarts + ")");
            return true;
        } catch (Exception e) {
            consecutiveEngineFailures++;
            engineRestarts++;
            BotLog.updateState(s -> {
                s.engineAlive = false;
                s.engineRestarts = engineRestarts;
            });
            BotLog.log(BotLog.Level.ERROR, "UCI",
                    "Stockfish init failed (" + consecutiveEngineFailures + "/" + MAX_ENGINE_RESTARTS + "): "
                            + e.getMessage());
            setStatus("ERROR", "Engine failed: " + e.getMessage());
            return false;
        }
    }

    private long step() {
        if (!TapService.ready()) {
            BotLog.logOnChange("acc", BotLog.Level.WARN, "TAP", "Accessibility service is OFF");
            setStatus("NO_ACCESSIBILITY", "Accessibility service off");
            return 600L;
        }
        BotLog.clearDedup("acc");

        TapService.Snapshot snap = TapService.inspectBoard();
        if (!snap.isComplete()) {
            String reason = snap.errorReason != null ? snap.errorReason : "no board on screen";
            BotLog.updateState(s -> s.windowPackage = snap.windowPackage);
            BotLog.logOnChange("board_vis", BotLog.Level.INFO, "BOARD", "Waiting for board: " + reason);
            setStatus("NO_BOARD", reason);
            return 400L;
        }
        BotLog.clearDedup("board_vis");
        BotLog.updateState(s -> s.windowPackage = snap.windowPackage);

        char[][] cur = snap.board;
        String why = ChessLogic.sanity(cur);
        if (why != null) {
            BotLog.logOnChange("sanity", BotLog.Level.WARN, "BOARD", "Board sanity rejected: " + why);
            setStatus("BOARD_UNCLEAR", "Board unclear: " + why);
            return 400L;
        }
        BotLog.clearDedup("sanity");

        long now = SystemClock.elapsedRealtime();

        // Settle guard: require 2 matching snapshots before acting on a changed or initial board.
        if (stable == null || !ChessLogic.same(cur, stable)) {
            if (pendingCandidate == null || !ChessLogic.same(cur, pendingCandidate)) {
                pendingCandidate = ChessLogic.copy(cur);
                candidateSeenAt = now;
                setStatus("SETTLING", "Board updating; confirming stable snapshot...");
                return SETTLE_DELAY_MS;
            }
            if (now - candidateSeenAt < 80L) {
                return 80L;
            }
        }
        pendingCandidate = null;

        if (stable == null) {
            stable = ChessLogic.copy(cur);
            castling.reset();
            castling.observeBoard(stable);
            epSquare = "-";
            plyCount = 0;

            if (ChessLogic.isStandardStart(stable) && !myColorWhite) {
                myTurn = false;
                BotLog.log(BotLog.Level.BOARD, "GAME",
                        "Initial board detected (Black); waiting for White's first move",
                        ChessLogic.formatBoard(stable));
                setStatus("WAITING_OPPONENT", "Start pos (Black): waiting for White");
            } else if (ChessLogic.inCheck(stable, !myColorWhite)) {
                myTurn = false;
                BotLog.log(BotLog.Level.WARN, "GAME",
                        "Initial board has opponent king in check; waiting for opponent",
                        ChessLogic.formatBoard(stable));
                setStatus("WAITING_OPPONENT", "Opponent in check; waiting for move");
            } else {
                myTurn = true;
                BotLog.log(BotLog.Level.BOARD, "GAME",
                        "Initial board captured (" + sideName() + " to move)",
                        ChessLogic.formatBoard(stable));
            }
            updatePublishedBoardState();
        } else if (!ChessLogic.same(cur, stable)) {
            onBoardChanged(cur);
        }

        if (paused) {
            setStatus("PAUSED", "Paused (" + (myTurn ? sideName() + " turn" : "waiting opponent") + ")");
            return 400L;
        }

        // Confirmation armed while user was viewing MainActivity: execute as soon as board is visible.
        if (awaitingConfirmMove != null) {
            if (confirmArmed) {
                String mv = awaitingConfirmMove;
                awaitingConfirmMove = null;
                confirmArmed = false;
                BotLog.updateState(s -> s.awaitingConfirmMove = "");
                dispatchPlannedMove(mv);
                return LOOP_INTERVAL_MS;
            }
            setStatus("AWAITING_CONFIRM", "Confirm " + awaitingConfirmMove
                    + (lastEngineResult != null ? " (" + lastEngineResult.formatScore() + ")" : ""));
            return 300L;
        }

        if (pendingMove != null) {
            if (now - pendingAt > CONFIRM_TIMEOUT_MS) {
                handlePendingMoveTimeout(now);
                return LOOP_INTERVAL_MS;
            }
            setStatus("CONFIRMING_MOVE", "Verifying " + pendingMove + "...");
            return 250L;
        }

        if (!myTurn) {
            setStatus("WAITING_OPPONENT", "Waiting for opponent move");
            return LOOP_INTERVAL_MS;
        }
        if (now < nextPlanAt) {
            return Math.min(LOOP_INTERVAL_MS, nextPlanAt - now);
        }

        // Pre-flight check: never send an illegal FEN where opponent king is already in check.
        if (ChessLogic.inCheck(stable, !myColorWhite)) {
            myTurn = false;
            BotLog.log(BotLog.Level.WARN, "GAME",
                    "Opponent king is in check; switching to wait for opponent");
            setStatus("WAITING_OPPONENT", "Opponent in check; waiting");
            updatePublishedBoardState();
            return LOOP_INTERVAL_MS;
        }

        if (!ensureEngine()) {
            return 800L;
        }

        String fen = currentFen();
        setStatus("THINKING", "Stockfish thinking (" + movetime + "ms)...");
        boolean human = getSharedPreferences(HumanPlay.PREFS, MODE_PRIVATE)
                .getBoolean(HumanPlay.ENABLED, true);
        HumanPlay.Decision decision = HumanPlay.search(engine, fen, movetime, stable, myColorWhite, human);
        Stockfish.Result res = decision.move;

        if (!running) return LOOP_INTERVAL_MS;

        if (res.engineDead) {
            consecutiveEngineFailures++;
            engineRestarts++;
            BotLog.updateState(s -> {
                s.engineAlive = false;
                s.engineRestarts = engineRestarts;
            });
            BotLog.log(BotLog.Level.ERROR, "UCI",
                    "Stockfish died during search (" + res.error + "); restarting");
            if (engine != null) { engine.close(); engine = null; }
            nextPlanAt = SystemClock.elapsedRealtime() + 1000L;
            setStatus("RECOVERING", "Engine crashed; recovering...");
            return 500L;
        }

        consecutiveEngineFailures = 0;
        lastEngineResult = res;
        publishEngineResult(res, decision.description);

        if (res.noLegalMoves) {
            myTurn = false;
            BotLog.log(BotLog.Level.ENGINE, "GAME",
                    "No legal moves (" + res.formatScore() + ") — game over or waiting for new board");
            setStatus("GAME_OVER", "Game over (" + res.formatScore() + ")");
            return 500L;
        }

        String mv = res.bestMove;
        if (!ChessLogic.validUciMove(mv) || !ChessLogic.canOriginateMove(stable, mv, myColorWhite)) {
            BotLog.log(BotLog.Level.ERROR, "UCI",
                    "Invalid/mismatched engine move '" + mv + "' for FEN " + fen);
            nextPlanAt = SystemClock.elapsedRealtime() + 1000L;
            setStatus("RECOVERING", "Rejected invalid move " + mv);
            return 500L;
        }

        debug("board\n" + ChessLogic.formatBoard(stable)
                + "\nfen " + fen
                + "\nmove " + mv + " eval=" + res.formatScore() + " d=" + res.depth
                + "\npv " + res.pv);

        BotLog.log(BotLog.Level.ENGINE, "UCI",
                decision.description + " | Move: " + mv + (res.ponder != null ? " (ponder " + res.ponder + ")" : "")
                        + " | eval " + res.formatScore()
                        + " | d" + res.depth + "/" + res.seldepth
                        + " | " + res.nodes + "n " + res.timeMs + "ms",
                res.pv.isEmpty() ? null : ("PV: " + res.pv));

        // Pre-tap re-verification: board might have moved or disappeared while Stockfish thought.
        TapService.Snapshot postSnap = TapService.inspectBoard();
        if (!postSnap.isComplete() || !ChessLogic.same(postSnap.board, stable)) {
            BotLog.log(BotLog.Level.WARN, "MOVE",
                    "Board changed/vanished during search; aborting tap of " + mv);
            setStatus("RECOVERING", "Board changed while thinking; re-syncing");
            return 200L;
        }

        if (confirmBeforeTap) {
            awaitingConfirmMove = mv;
            confirmArmed = false;
            BotLog.updateState(s -> s.awaitingConfirmMove = mv);
            BotLog.log(BotLog.Level.MOVE, "MOVE",
                    "Awaiting manual confirmation to tap " + mv + " (" + res.formatScore() + ")");
            setStatus("AWAITING_CONFIRM", "Confirm " + mv + " (" + res.formatScore() + ")");
            return 300L;
        }

        dispatchPlannedMove(mv);
        return LOOP_INTERVAL_MS;
    }

    private void onBoardChanged(char[][] cur) {
        if (ChessLogic.isStandardStart(cur)) {
            castling.reset();
            plyCount = 0;
            if (engine != null && engine.isAlive()) engine.newGame();
        } else {
            castling.observeBoard(cur);
        }

        ChessLogic.Transition tr = ChessLogic.classifyTransition(
                stable, expectedBoard, cur, myColorWhite);

        String attempted = pendingMove;
        awaitingConfirmMove = null;
        confirmArmed = false;

        switch (tr.kind) {
            case CONFIRMED_EXACT:
                epSquare = ChessLogic.detectEnPassant(stable, cur, myColorWhite);
                lastMove = attempted != null ? attempted : "-";
                pendingMove = null;
                expectedBoard = null;
                retries = 0;
                myTurn = false;
                plyCount++;
                BotLog.log(BotLog.Level.MOVE, "GAME",
                        "Confirmed " + lastMove + " (" + tr.summary + "); waiting for opponent",
                        ChessLogic.formatBoard(cur));
                setStatus("WAITING_OPPONENT", "Played " + lastMove + "; waiting opponent");
                break;

            case CONFIRMED_WITH_REPLY:
                epSquare = expectedBoard != null
                        ? ChessLogic.detectEnPassant(expectedBoard, cur, !myColorWhite) : "-";
                lastMove = attempted != null ? attempted : "-";
                pendingMove = null;
                expectedBoard = null;
                retries = 0;
                myTurn = true;
                plyCount += 2;
                BotLog.log(BotLog.Level.MOVE, "GAME",
                        "Confirmed " + lastMove + " + fast opponent reply (" + tr.summary + ")",
                        ChessLogic.formatBoard(cur));
                setStatus("READY", "Opponent replied quickly; our turn");
                break;

            case OTHER_OWN_MOVE:
                epSquare = ChessLogic.detectEnPassant(stable, cur, myColorWhite);
                pendingMove = null;
                expectedBoard = null;
                retries = 0;
                myTurn = false;
                plyCount++;
                BotLog.log(BotLog.Level.WARN, "GAME",
                        "Own move differed from pending " + attempted + " (" + tr.summary + "); waiting opponent");
                setStatus("WAITING_OPPONENT", "Board changed (own move); waiting");
                break;

            case OPPONENT_MOVED:
                epSquare = ChessLogic.detectEnPassant(stable, cur, !myColorWhite);
                myTurn = true;
                plyCount++;
                BotLog.log(BotLog.Level.BOARD, "GAME",
                        "Opponent moved (" + tr.summary + "); " + sideName() + " to play",
                        ChessLogic.formatBoard(cur));
                setStatus("READY", "Opponent moved; our turn");
                break;

            case OWN_MOVE_OBSERVED:
                epSquare = ChessLogic.detectEnPassant(stable, cur, myColorWhite);
                myTurn = false;
                plyCount++;
                BotLog.log(BotLog.Level.INFO, "GAME",
                        "Observed own side move (" + tr.summary + "); waiting for opponent");
                setStatus("WAITING_OPPONENT", "Waiting for opponent");
                break;

            case UNEXPECTED_CHANGE:
                // The board changed, but not in the way our move predicts.
                // Do not replay a stale move on a new position.
                epSquare = "-";
                pendingMove = null;
                expectedBoard = null;
                retries = 0;
                myTurn = false;
                BotLog.log(BotLog.Level.WARN, "GAME",
                        "Unexpected board change while " + attempted + " pending (" + tr.summary + "); waiting",
                        ChessLogic.formatBoard(cur));
                setStatus("RECOVERING", "Unexpected board change; waiting");
                break;

            case BOARD_JUMP:
            default:
                epSquare = "-";
                pendingMove = null;
                expectedBoard = null;
                retries = 0;
                if (ChessLogic.isStandardStart(cur)) {
                    myTurn = myColorWhite;
                    BotLog.log(BotLog.Level.BOARD, "GAME",
                            "New game detected at start position (" + (myTurn ? "our turn" : "waiting White") + ")",
                            ChessLogic.formatBoard(cur));
                    setStatus(myTurn ? "READY" : "WAITING_OPPONENT",
                            myTurn ? "New game; our turn" : "New game; waiting White");
                } else {
                    boolean oppInCheck = ChessLogic.inCheck(cur, !myColorWhite);
                    myTurn = !oppInCheck;
                    BotLog.log(BotLog.Level.WARN, "GAME",
                            "Position jumped (" + tr.summary + "); resynced",
                            ChessLogic.formatBoard(cur));
                    setStatus(myTurn ? "READY" : "WAITING_OPPONENT", "Position updated");
                }
                break;
        }

        stable = ChessLogic.copy(cur);
        if (ChessLogic.isStandardStart(stable)) {
            myTurn = myColorWhite;
        }
        updatePublishedBoardState();
    }

    private void dispatchPlannedMove(String mv) {
        setStatus("TAPPING", "Playing " + mv + "...");
        BotLog.log(BotLog.Level.MOVE, "TAP", "Executing move " + mv);

        int res = tapMove(mv);
        if (res == 0) {
            nextPlanAt = SystemClock.elapsedRealtime() + 1200L;
            BotLog.log(BotLog.Level.WARN, "TAP",
                    "Source tap failed for " + mv + " (" + TapService.lastDetail + "); retrying shortly");
            setStatus("RECOVERING", "Tap rejected (" + TapService.lastDetail + "); retrying");
            return;
        }

        pendingMove = mv;
        expectedBoard = ChessLogic.applyMove(stable, mv);
        retries = 0;
        if (res == 1) {
            // Destination failed after source succeeded: schedule quick destination recovery.
            pendingAt = SystemClock.elapsedRealtime() - (CONFIRM_TIMEOUT_MS - 650L);
            BotLog.log(BotLog.Level.WARN, "TAP",
                    "Destination tap failed after source for " + mv + " (" + TapService.lastDetail + ")");
            setStatus("RECOVERING", "Partial tap on " + mv + "; recovering...");
        } else {
            pendingAt = SystemClock.elapsedRealtime();
            setStatus("CONFIRMING_MOVE", "Verifying " + mv + "...");
        }
        BotLog.updateState(s -> {
            s.pendingMove = mv;
            s.tapCount = TapService.count;
            s.tapMethod = TapService.last;
        });
    }

    private void handlePendingMoveTimeout(long now) {
        if (retries < MAX_RETRIES) {
            retries++;
            setStatus("RECOVERING", "Recovering " + pendingMove + " (attempt " + retries + "/" + MAX_RETRIES + ")");
            BotLog.log(BotLog.Level.WARN, "TAP",
                    "Move " + pendingMove + " unconfirmed after timeout; recovery #" + retries);

            if (retries == 1) {
                // Phase 1: if source remained selected, tapping destination alone completes the move.
                int tf = pendingMove.charAt(2) - 'a', tr = pendingMove.charAt(3) - '1';
                if (TapService.clickSquare(tf, tr)) {
                    if (pendingMove.length() >= 5) handlePromotion(pendingMove);
                    sleep(420L);
                    TapService.Snapshot check = TapService.inspectBoard();
                    if (check.isComplete() && !ChessLogic.same(check.board, stable)) {
                        BotLog.log(BotLog.Level.MOVE, "TAP",
                                "Destination-only recovery succeeded for " + pendingMove);
                        pendingAt = SystemClock.elapsedRealtime();
                        return;
                    }
                }
            }

            int tapRes = tapMove(pendingMove);
            if (tapRes < 2) {
                BotLog.log(BotLog.Level.WARN, "TAP",
                        "Recovery tap incomplete (" + tapRes + "/2: " + TapService.lastDetail + ")");
            }
            pendingAt = SystemClock.elapsedRealtime();
            return;
        }

        // Recovery exhausted: check whether Chess.com rejected an invalid castling right.
        if (ChessLogic.isCastlingMove(pendingMove) && castling.revokeMove(pendingMove)) {
            String rejected = pendingMove;
            pendingMove = null;
            expectedBoard = null;
            retries = 0;
            myTurn = true;
            nextPlanAt = now + 200L;
            BotLog.log(BotLog.Level.WARN, "GAME",
                    "Castling move " + rejected + " was rejected; revoked castling right and recalculating");
            setStatus("RECOVERING", "Castling unavailable; recalculating...");
            updatePublishedBoardState();
            return;
        }

        // The screen never changed; do not keep replaying this move blindly.
        String failed = pendingMove;
        pendingMove = null;
        expectedBoard = null;
        retries = 0;
        myTurn = false;
        BotLog.updateState(s -> s.pendingMove = "-");
        BotLog.log(BotLog.Level.ERROR, "TAP",
                "Move " + failed + " not confirmed after " + MAX_RETRIES + " recovery attempts; waiting (use Resync if your turn)");
        setStatus("RECOVERING", "Move not confirmed; waiting / tap SYNC");
    }

    /**
     * Clicks the source then the target square, and handles promotion modal with retries.
     * Returns 0 if source tap failed, 1 if source succeeded but destination failed, 2 if both dispatched.
     */
    private int tapMove(String mv) {
        int ff = mv.charAt(0) - 'a', fr = mv.charAt(1) - '1';
        int tf = mv.charAt(2) - 'a', tr = mv.charAt(3) - '1';
        if (!TapService.clickSquare(ff, fr)) return 0;
        sleep(280L);
        if (!TapService.clickSquare(tf, tr)) return 1;
        if (mv.length() >= 5) handlePromotion(mv);
        return 2;
    }

    private void handlePromotion(String mv) {
        String promotion = mv.substring(4, 5).toLowerCase();
        String piece = promotion.equals("n") ? "knight"
                : promotion.equals("b") ? "bishop"
                : promotion.equals("r") ? "rook" : "queen";
        sleep(450L);
        for (int attempt = 0; attempt < 3; attempt++) {
            if (TapService.clickByText(piece)) {
                BotLog.log(BotLog.Level.MOVE, "TAP", "Selected promotion piece: " + piece);
                return;
            }
            sleep(250L);
        }
        BotLog.log(BotLog.Level.WARN, "TAP",
                "Promotion picker button '" + piece + "' not found (" + TapService.lastDetail + ")");
    }

    private String currentFen() {
        return ChessLogic.buildFen(stable, myColorWhite, castling, epSquare, 0, (plyCount / 2) + 1);
    }

    private String sideName() {
        return myColorWhite ? "White" : "Black";
    }

    private void updatePublishedBoardState() {
        if (stable == null) return;
        final String ascii = ChessLogic.formatBoard(stable);
        final String fen = currentFen();
        final int ply = plyCount;
        final String lm = lastMove;
        final String pm = pendingMove != null ? pendingMove : "-";
        BotLog.updateState(s -> {
            s.sideWhite = myColorWhite;
            s.boardText = ascii;
            s.fen = fen;
            s.plyCount = ply;
            s.lastMove = lm;
            s.pendingMove = pm;
            s.tapCount = TapService.count;
            s.tapMethod = TapService.last;
        });
    }

    private void publishEngineResult(Stockfish.Result res, String description) {
        final String eval = res.formatScore();
        BotLog.updateState(s -> {
            s.choice = res.bestMove == null ? "" : res.bestMove + "  ·  " + description;
            s.engineEval = eval;
            s.engineDepth = res.depth;
            s.engineSelDepth = res.seldepth;
            s.engineNodes = res.nodes;
            s.engineTimeMs = res.timeMs;
            s.enginePv = res.pv == null || res.pv.isEmpty() ? "-" : res.pv;
        });
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
    }

    private void debug(String text) {
        long now = SystemClock.elapsedRealtime();
        if (now - debugAt < 500L) return;
        debugAt = now;
        try {
            File dir = getExternalFilesDir(null);
            if (dir == null) return;
            dir.mkdirs();
            try (FileOutputStream o = new FileOutputStream(new File(dir, "debug.txt"), false)) {
                o.write(text.getBytes("UTF-8"));
            }
        } catch (Exception ignored) {}
    }

    private void setStatus(String stateCode, String s) {
        String key = stateCode + "|" + s + "|" + TapService.count + "|" + TapService.last
                + "|" + myColorWhite + "|" + paused + "|" + confirmBeforeTap;
        if (key.equals(lastStatusKey)) return;
        lastStatusKey = key;
        BotLog.updateState(st -> {
            st.botState = stateCode;
            st.statusMessage = s;
            st.tapCount = TapService.count;
            st.tapMethod = TapService.last;
            st.sideWhite = myColorWhite;
            st.paused = paused;
            st.confirmBeforeTap = confirmBeforeTap;
        });
        mainHandler.post(this::refreshOverlay);
    }

    private void refreshOverlay() {
        if (overlay == null || overlayTitle == null || overlayInfo == null) return;
        BotLog.State st = BotLog.getState();
        String sideTag = st.sideWhite ? "W" : "B";
        overlayTitle.setText("ChessBot [" + sideTag + "] · " + st.botState);

        String evalStr = !"-".equals(st.engineEval)
                ? (" (" + st.engineEval + " d" + st.engineDepth + ")") : "";
        String moveLine = st.awaitingConfirmMove != null && !st.awaitingConfirmMove.isEmpty()
                ? ("Confirm tap: " + st.awaitingConfirmMove + evalStr)
                : (st.statusMessage + "\nLast: " + st.lastMove + evalStr
                        + " | Taps: " + TapService.count + " (" + TapService.last + ")");
        overlayInfo.setText(moveLine);

        boolean awaitConfirm = st.awaitingConfirmMove != null && !st.awaitingConfirmMove.isEmpty();
        btnConfirm.setVisibility(awaitConfirm ? View.VISIBLE : View.GONE);
        btnSkip.setVisibility(awaitConfirm ? View.VISIBLE : View.GONE);
        if (awaitConfirm) btnConfirm.setText("PLAY " + st.awaitingConfirmMove);

        btnPause.setVisibility(awaitConfirm ? View.GONE : View.VISIBLE);
        btnSync.setVisibility(awaitConfirm ? View.GONE : View.VISIBLE);
        btnPause.setText(st.paused ? "RESUME" : "PAUSE");
    }

    private void showOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            BotLog.log(BotLog.Level.WARN, "UI", "Overlay permission off; running headless (check in-app console)");
            return;
        }
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (wm == null) return;

        overlay = new LinearLayout(this);
        overlay.setOrientation(LinearLayout.VERTICAL);
        android.graphics.drawable.GradientDrawable panel = new android.graphics.drawable.GradientDrawable();
        panel.setColor(0xF5132227);
        panel.setCornerRadius(12 * getResources().getDisplayMetrics().density);
        panel.setStroke(2, 0xFF39645C);
        overlay.setBackground(panel);
        overlay.setPadding(20, 14, 20, 14);

        overlayTitle = new TextView(this);
        overlayTitle.setTextColor(0xFF86E7CA);
        overlayTitle.setTextSize(12);
        overlayTitle.setText("ChessBot · STARTING");
        overlay.addView(overlayTitle);

        overlayInfo = new TextView(this);
        overlayInfo.setTextColor(0xFFE2E8F0);
        overlayInfo.setTextSize(11);
        overlayInfo.setPadding(0, 4, 0, 8);
        overlayInfo.setText("starting...");
        overlay.addView(overlayInfo);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);

        btnConfirm = compactOverlayButton("PLAY", 0xFF15803D, v -> postToBot(this::handleConfirmAction));
        btnConfirm.setVisibility(View.GONE);
        btnSkip = compactOverlayButton("SKIP", 0xFF9A3412, v -> postToBot(this::handleSkipAction));
        btnSkip.setVisibility(View.GONE);
        btnPause = compactOverlayButton("PAUSE", 0xFF334155, v -> postToBot(() -> setPaused(!paused)));
        btnSync = compactOverlayButton("SYNC", 0xFF14695E, v -> postToBot(this::handleResyncAction));
        Button btnLog = compactOverlayButton("LOG", 0xFF475569, v -> {
            Intent open = new Intent(this, MainActivity.class)
                    .putExtra("logs", true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(open);
        });
        Button btnStop = compactOverlayButton("STOP", 0xFF893A48, v -> stopSelf());

        row.addView(btnConfirm);
        row.addView(btnSkip);
        row.addView(btnPause);
        row.addView(btnSync);
        row.addView(btnLog);
        row.addView(btnStop);
        overlay.addView(row);

        overlayLp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        overlayLp.gravity = Gravity.TOP | Gravity.START;
        overlayLp.x = 24;
        overlayLp.y = 140;

        attachDragHandler(overlayTitle);
        attachDragHandler(overlayInfo);

        try {
            wm.addView(overlay, overlayLp);
        } catch (Exception e) {
            BotLog.log(BotLog.Level.ERROR, "UI", "Failed to show overlay: " + e.getMessage());
            overlay = null;
        }
    }

    private Button compactOverlayButton(String label, int bgColor, View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(true);
        b.setTextSize(10);
        b.setTextColor(0xFFFFFFFF);
        android.graphics.drawable.GradientDrawable chip = new android.graphics.drawable.GradientDrawable();
        chip.setCornerRadius(6 * getResources().getDisplayMetrics().density);
        chip.setColor(bgColor);
        b.setBackground(chip);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(16, 10, 16, 10);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.setMargins(0, 0, 8, 0);
        b.setLayoutParams(p);
        b.setOnClickListener(listener);
        return b;
    }

    private void attachDragHandler(View handle) {
        handle.setOnTouchListener(new View.OnTouchListener() {
            private int startX, startY;
            private float touchX, touchY;

            @Override
            public boolean onTouch(View v, MotionEvent ev) {
                if (overlay == null || overlayLp == null || wm == null) return false;
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        startX = overlayLp.x;
                        startY = overlayLp.y;
                        touchX = ev.getRawX();
                        touchY = ev.getRawY();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        overlayLp.x = startX + Math.round(ev.getRawX() - touchX);
                        overlayLp.y = startY + Math.round(ev.getRawY() - touchY);
                        try { wm.updateViewLayout(overlay, overlayLp); } catch (Exception ignored) {}
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    @Override
    public void onDestroy() {
        running = false;
        if (handler != null) handler.removeCallbacksAndMessages(null);
        if (overlay != null && wm != null) {
            try { wm.removeView(overlay); } catch (Exception ignored) {}
            overlay = null;
        }
        if (engine != null) {
            engine.close();
            engine = null;
        }
        if (thread != null) thread.quitSafely();
        BotLog.updateState(s -> {
            s.running = false;
            s.paused = false;
            s.engineAlive = false;
            s.awaitingConfirmMove = "";
            s.pendingMove = "-";
            s.botState = "IDLE";
            s.statusMessage = "Stopped";
        });
        BotLog.log(BotLog.Level.INFO, "BOT", "BotService stopped");
        super.onDestroy();
    }
}
