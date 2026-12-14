package com.antigem.chessbot;

import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Thread-safe structured event log and live state store shared across
 * BotService, TapService, Stockfish, and MainActivity.
 */
public final class BotLog {
    public static final int MAX_ENTRIES = 350;

    public enum Level {
        INFO, BOARD, ENGINE, MOVE, WARN, ERROR
    }

    public static final class Entry {
        public final long seq;
        public final long wallTimeMs;
        public final String timeText;
        public final Level level;
        public final String tag;
        public final String message;
        public final String detail;

        Entry(long seq, long wallTimeMs, String timeText, Level level,
              String tag, String message, String detail) {
            this.seq = seq;
            this.wallTimeMs = wallTimeMs;
            this.timeText = timeText;
            this.level = level;
            this.tag = tag;
            this.message = message;
            this.detail = detail;
        }

        public String formatLine() {
            StringBuilder sb = new StringBuilder();
            sb.append(timeText).append(" [").append(level.name()).append('/')
                    .append(tag).append("] ").append(message);
            if (detail != null && !detail.isEmpty()) {
                sb.append('\n').append(detail);
            }
            return sb.toString();
        }
    }

    /** Immutable snapshot of live bot, board, engine, and tap status. */
    public static final class State {
        public String botState = "IDLE";
        public String statusMessage = "Idle";
        public boolean running;
        public boolean paused;
        public boolean sideWhite = true;
        public long movetimeMs = 700L;
        public boolean confirmBeforeTap;
        public String windowPackage = "-";
        public String boardText = "(no board captured yet)";
        public String fen = "-";
        public int plyCount;
        public String lastMove = "-";
        public String pendingMove = "-";
        public String awaitingConfirmMove = "";
        public String choice = "";
        public String engineEval = "-";
        public int engineDepth;
        public int engineSelDepth;
        public long engineNodes;
        public long engineTimeMs;
        public String enginePv = "-";
        public boolean engineAlive;
        public int engineRestarts;
        public int tapCount;
        public String tapMethod = "-";
        public long updatedAtMs;

        public State() {}

        public State(State o) {
            botState = o.botState;
            statusMessage = o.statusMessage;
            running = o.running;
            paused = o.paused;
            sideWhite = o.sideWhite;
            movetimeMs = o.movetimeMs;
            confirmBeforeTap = o.confirmBeforeTap;
            windowPackage = o.windowPackage;
            boardText = o.boardText;
            fen = o.fen;
            plyCount = o.plyCount;
            lastMove = o.lastMove;
            pendingMove = o.pendingMove;
            awaitingConfirmMove = o.awaitingConfirmMove;
            choice = o.choice;
            engineEval = o.engineEval;
            engineDepth = o.engineDepth;
            engineSelDepth = o.engineSelDepth;
            engineNodes = o.engineNodes;
            engineTimeMs = o.engineTimeMs;
            enginePv = o.enginePv;
            engineAlive = o.engineAlive;
            engineRestarts = o.engineRestarts;
            tapCount = o.tapCount;
            tapMethod = o.tapMethod;
            updatedAtMs = o.updatedAtMs;
        }
    }

    public interface Listener {
        void onBotLogUpdated();
    }

    public interface UiDispatcher {
        void dispatch(Runnable r);
    }

    public interface StateMutator {
        void apply(State s);
    }

    private static final Object LOCK = new Object();
    private static final List<Entry> ENTRIES = new ArrayList<>();
    private static final Map<String, String> DEDUP = new HashMap<>();
    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();
    private static final SimpleDateFormat TIME_FMT =
            new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);

    private static long nextSeq = 1L;
    private static State state = new State();
    private static volatile UiDispatcher uiDispatcher;
    private static volatile File logFile;

    private BotLog() {}

    public static void setUiDispatcher(UiDispatcher dispatcher) {
        uiDispatcher = dispatcher;
    }

    public static void setLogFile(File file) {
        logFile = file;
    }

    public static void addListener(Listener l) {
        if (l != null) LISTENERS.addIfAbsent(l);
    }

    public static void removeListener(Listener l) {
        if (l != null) LISTENERS.remove(l);
    }

    public static void log(Level level, String tag, String message) {
        log(level, tag, message, null);
    }

    public static void log(Level level, String tag, String message, String detail) {
        if (level == null) level = Level.INFO;
        if (tag == null) tag = "BOT";
        if (message == null) message = "";
        Entry entry;
        synchronized (LOCK) {
            long now = System.currentTimeMillis();
            String ts = TIME_FMT.format(new Date(now));
            entry = new Entry(nextSeq++, now, ts, level, tag, message, detail);
            ENTRIES.add(entry);
            while (ENTRIES.size() > MAX_ENTRIES) {
                ENTRIES.remove(0);
            }
        }
        appendToFile(entry);
        notifyListeners();
    }

    /** Logs only when {@code message} differs from the previous message under {@code key}. */
    public static void logOnChange(String key, Level level, String tag, String message) {
        synchronized (LOCK) {
            String prev = DEDUP.get(key);
            if (message.equals(prev)) return;
            DEDUP.put(key, message);
        }
        log(level, tag, message, null);
    }

    public static void clearDedup(String key) {
        synchronized (LOCK) {
            DEDUP.remove(key);
        }
    }

    public static void updateState(StateMutator mutator) {
        synchronized (LOCK) {
            mutator.apply(state);
            state.updatedAtMs = System.currentTimeMillis();
        }
        notifyListeners();
    }

    public static State getState() {
        synchronized (LOCK) {
            return new State(state);
        }
    }

    public static List<Entry> getEntries() {
        synchronized (LOCK) {
            return new ArrayList<>(ENTRIES);
        }
    }

    public static void clearLogs() {
        synchronized (LOCK) {
            ENTRIES.clear();
            DEDUP.clear();
        }
        notifyListeners();
    }

    public static String formatEntries(List<Entry> list) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append('\n');
            sb.append(list.get(i).formatLine());
        }
        return sb.toString();
    }

    private static void appendToFile(Entry entry) {
        File f = logFile;
        if (f == null) return;
        try {
            File parent = f.getParentFile();
            if (parent != null) parent.mkdirs();
            try (FileOutputStream o = new FileOutputStream(f, true)) {
                o.write((entry.formatLine() + "\n").getBytes("UTF-8"));
            }
        } catch (Exception ignored) {}
    }

    private static void notifyListeners() {
        if (LISTENERS.isEmpty()) return;
        Runnable task = new Runnable() {
            @Override
            public void run() {
                for (Listener l : LISTENERS) {
                    try { l.onBotLogUpdated(); } catch (Exception ignored) {}
                }
            }
        };
        UiDispatcher d = uiDispatcher;
        if (d != null) d.dispatch(task);
        else task.run();
    }
}
