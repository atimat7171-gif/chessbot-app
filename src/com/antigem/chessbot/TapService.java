package com.antigem.chessbot;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Injects taps and reads the Chess.com board through the accessibility tree.
 *
 * Chess.com exposes every square as a node ("White Pawn on e2",
 * "e4, empty"), so the board can be read exactly, without any image
 * recognition, in any board theme.
 */
public class TapService extends AccessibilityService {
    private static final String SELF_PACKAGE = "com.antigem.chessbot";
    private static final int NODE_LIMIT = 40000;

    private static volatile TapService instance;
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    public static volatile int count;
    public static volatile String last = "-";
    public static volatile String lastDetail = "-";

    private static final Pattern PIECE = Pattern.compile(
            "(White|Black)\\s+(Pawn|Knight|Bishop|Rook|Queen|King)\\s+on\\s+([a-h])([1-8])",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern EMPTY = Pattern.compile(
            "^\\s*([a-h])([1-8])\\s*,\\s*empty\\b", Pattern.CASE_INSENSITIVE);

    public static boolean ready() {
        return instance != null;
    }

    public static final class Snapshot {
        public final char[][] board = new char[8][8];
        private final boolean[][] seen = new boolean[8][8];
        public final Rect boardBounds = new Rect();
        public int pieces;
        public int empty;
        public int seenCount;
        public String windowPackage = "-";
        public String errorReason;
        public long capturedAtMs;

        Snapshot() {
            for (char[] row : board) java.util.Arrays.fill(row, '.');
        }

        public boolean isComplete() {
            return errorReason == null && seenCount == 64;
        }
    }

    private static final class ParsedSquare {
        final int file;
        final int rank;
        final char piece;

        ParsedSquare(int file, int rank, char piece) {
            this.file = file;
            this.rank = rank;
            this.piece = piece;
        }
    }

    /** Reads all 64 squares of the board, or null when the board is not shown. */
    public static Snapshot snapshot() {
        Snapshot snap = inspectBoard();
        return snap.isComplete() ? snap : null;
    }

    /** Reads the board and always returns a Snapshot with diagnostic details. */
    public static Snapshot inspectBoard() {
        TapService s = instance;
        if (s == null) {
            Snapshot err = new Snapshot();
            err.errorReason = "accessibility_off";
            return err;
        }

        List<AccessibilityNodeInfo> candidates = candidateRoots(s, false);
        if (candidates.isEmpty()) {
            Snapshot err = new Snapshot();
            err.errorReason = "no_active_window";
            return err;
        }

        Snapshot best = null;
        for (AccessibilityNodeInfo root : candidates) {
            Snapshot snap = readSnapshotFromRoot(root);
            if (snap.isComplete()) return snap;
            if (best == null || snap.seenCount > best.seenCount) {
                best = snap;
            }
        }
        if (best == null) {
            best = new Snapshot();
            best.errorReason = "no_active_window";
        } else if (best.errorReason == null) {
            best.errorReason = best.seenCount == 0
                    ? "no_board_nodes (pkg=" + best.windowPackage + ")"
                    : "partial_board " + best.seenCount + "/64 (pkg=" + best.windowPackage + ")";
        }
        return best;
    }

    private static List<AccessibilityNodeInfo> candidateRoots(TapService s, boolean includeSelf) {
        List<AccessibilityNodeInfo> roots = new ArrayList<>();
        AccessibilityNodeInfo active = s.getRootInActiveWindow();
        if (active != null) {
            String pkg = active.getPackageName() == null ? "" : active.getPackageName().toString();
            if (includeSelf || !SELF_PACKAGE.equals(pkg)) {
                roots.add(active);
            }
        }
        try {
            List<AccessibilityWindowInfo> wins = s.getWindows();
            if (wins != null) {
                for (AccessibilityWindowInfo w : wins) {
                    if (w == null) continue;
                    int type = w.getType();
                    if (type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY
                            || type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                        continue;
                    }
                    AccessibilityNodeInfo wr = w.getRoot();
                    if (wr == null) continue;
                    String pkg = wr.getPackageName() == null ? "" : wr.getPackageName().toString();
                    if (!includeSelf && SELF_PACKAGE.equals(pkg)) continue;
                    if (!roots.contains(wr)) roots.add(wr);
                }
            }
        } catch (Exception ignored) {}
        return roots;
    }

    private static Snapshot readSnapshotFromRoot(AccessibilityNodeInfo root) {
        Snapshot snap = new Snapshot();
        snap.capturedAtMs = SystemClock.elapsedRealtime();
        CharSequence pkg = root.getPackageName();
        snap.windowPackage = pkg == null ? "-" : pkg.toString();

        Deque<AccessibilityNodeInfo> stack = new ArrayDeque<>();
        stack.push(root);
        int guard = 0;
        Rect tmp = new Rect();

        while (!stack.isEmpty() && guard++ < NODE_LIMIT) {
            AccessibilityNodeInfo n = stack.pop();
            CharSequence cd = n.getContentDescription();
            if (cd != null) {
                ParsedSquare sq = parseSquare(cd.toString());
                if (sq != null) {
                    int row = 7 - sq.rank;
                    if (!recordSquare(snap, row, sq.file, sq.piece)) {
                        snap.errorReason = "conflict on " + (char) ('a' + sq.file) + (char) ('1' + sq.rank);
                        return snap;
                    }
                    n.getBoundsInScreen(tmp);
                    if (tmp.width() > 0 && tmp.height() > 0) {
                        snap.boardBounds.union(tmp);
                    }
                }
            }
            for (int i = 0; i < n.getChildCount(); i++) {
                AccessibilityNodeInfo c = n.getChild(i);
                if (c != null) stack.push(c);
            }
        }
        if (snap.seenCount < 64) {
            snap.errorReason = snap.seenCount == 0
                    ? "no_board_nodes (pkg=" + snap.windowPackage + ")"
                    : "partial_board " + snap.seenCount + "/64 (pkg=" + snap.windowPackage + ")";
        }
        return snap;
    }

    private static ParsedSquare parseSquare(String text) {
        if (text == null || text.isEmpty()) return null;
        Matcher m = PIECE.matcher(text);
        if (m.find()) {
            int file = m.group(3).charAt(0) - 'a';
            int rank = m.group(4).charAt(0) - '1';
            boolean white = m.group(1).equalsIgnoreCase("white");
            return new ParsedSquare(file, rank, piece(m.group(2), white));
        }
        Matcher empty = EMPTY.matcher(text);
        if (empty.find()) {
            int file = empty.group(1).charAt(0) - 'a';
            int rank = empty.group(2).charAt(0) - '1';
            return new ParsedSquare(file, rank, '.');
        }
        return null;
    }

    private static boolean recordSquare(Snapshot snap, int row, int file, char piece) {
        if (snap.seen[row][file]) return snap.board[row][file] == piece;
        snap.seen[row][file] = true;
        snap.board[row][file] = piece;
        snap.seenCount++;
        if (piece == '.') snap.empty++;
        else snap.pieces++;
        return true;
    }

    private static char piece(String name, boolean white) {
        char ch;
        if (name.equalsIgnoreCase("pawn")) ch = 'P';
        else if (name.equalsIgnoreCase("knight")) ch = 'N';
        else if (name.equalsIgnoreCase("bishop")) ch = 'B';
        else if (name.equalsIgnoreCase("rook")) ch = 'R';
        else if (name.equalsIgnoreCase("queen")) ch = 'Q';
        else if (name.equalsIgnoreCase("king")) ch = 'K';
        else ch = '?';
        return white ? ch : Character.toLowerCase(ch);
    }

    /** Clicks the node of a chess square; falls back to a tap on its centre. */
    public static boolean clickSquare(int file, int rank) {
        TapService s = instance;
        if (s == null) {
            lastDetail = "accessibility_off";
            return false;
        }
        String name = "" + (char) ('a' + file) + (char) ('1' + rank);
        List<AccessibilityNodeInfo> roots = candidateRoots(s, false);
        AccessibilityNodeInfo node = null;
        for (AccessibilityNodeInfo root : roots) {
            node = findSquare(root, file, rank);
            if (node != null) break;
        }
        if (node == null) {
            lastDetail = "square_not_found@" + name;
            return false;
        }
        if (node.isClickable() && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            count++;
            last = "node";
            lastDetail = "node@" + name;
            return true;
        }
        Rect r = new Rect();
        node.getBoundsInScreen(r);
        if (r.width() <= 0 || r.height() <= 0) {
            lastDetail = "empty_bounds@" + name;
            return false;
        }
        boolean ok = tap(r.centerX(), r.centerY());
        lastDetail = (ok ? "gesture@" : "gesture_fail@") + name + "(" + r.centerX() + "," + r.centerY() + ")";
        return ok;
    }

    private static AccessibilityNodeInfo findSquare(AccessibilityNodeInfo root, int file, int rank) {
        Deque<AccessibilityNodeInfo> stack = new ArrayDeque<>();
        stack.push(root);
        int guard = 0;
        AccessibilityNodeInfo emptyMatch = null;
        while (!stack.isEmpty() && guard++ < NODE_LIMIT) {
            AccessibilityNodeInfo n = stack.pop();
            CharSequence cd = n.getContentDescription();
            if (cd != null) {
                ParsedSquare sq = parseSquare(cd.toString());
                if (sq != null && sq.file == file && sq.rank == rank) {
                    if (sq.piece != '.') return n;
                    if (emptyMatch == null) emptyMatch = n;
                }
            }
            for (int i = 0; i < n.getChildCount(); i++) {
                AccessibilityNodeInfo c = n.getChild(i);
                if (c != null) stack.push(c);
            }
        }
        return emptyMatch;
    }

    /**
     * Clicks a short labelled control (used by the promotion picker). Square
     * labels such as "White Queen on d1" are skipped on purpose.
     */
    public static boolean clickByText(String needle) {
        TapService s = instance;
        if (s == null || needle == null || needle.isEmpty()) return false;
        String lowNeedle = needle.toLowerCase();
        List<AccessibilityNodeInfo> roots = candidateRoots(s, false);

        // Prefer visible nodes first, then fall back to any matching node with valid bounds.
        for (int pass = 0; pass < 2; pass++) {
            boolean requireVisible = (pass == 0);
            for (AccessibilityNodeInfo root : roots) {
                AccessibilityNodeInfo match = findTextNode(root, lowNeedle, requireVisible);
                if (match != null) {
                    if (match.isClickable() && match.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        count++;
                        last = "node";
                        lastDetail = "node_text@" + needle;
                        return true;
                    }
                    Rect r = new Rect();
                    match.getBoundsInScreen(r);
                    if (r.width() > 0 && r.height() > 0) {
                        boolean ok = tap(r.centerX(), r.centerY());
                        lastDetail = (ok ? "gesture_text@" : "gesture_text_fail@") + needle;
                        return ok;
                    }
                }
            }
        }
        lastDetail = "text_not_found@" + needle;
        return false;
    }

    private static AccessibilityNodeInfo findTextNode(AccessibilityNodeInfo root,
                                                      String lowNeedle, boolean requireVisible) {
        Deque<AccessibilityNodeInfo> stack = new ArrayDeque<>();
        stack.push(root);
        int guard = 0;
        while (!stack.isEmpty() && guard++ < NODE_LIMIT) {
            AccessibilityNodeInfo n = stack.pop();
            String t = n.getContentDescription() == null ? "" : n.getContentDescription().toString();
            if (t.isEmpty() && n.getText() != null) t = n.getText().toString();
            String low = t.toLowerCase();
            if (!t.isEmpty() && low.contains(lowNeedle) && !low.contains(" on ")
                    && parseSquare(t) == null) {
                if (!requireVisible || n.isVisibleToUser()) {
                    return n;
                }
            }
            for (int i = 0; i < n.getChildCount(); i++) {
                AccessibilityNodeInfo c = n.getChild(i);
                if (c != null) stack.push(c);
            }
        }
        return null;
    }

    public static boolean tap(int x, int y) {
        TapService s = instance;
        if (s == null || x < 0 || y < 0) return false;
        Path p = new Path();
        p.moveTo(x, y);
        p.lineTo(x + 1, y + 1);
        GestureDescription.StrokeDescription stroke =
                new GestureDescription.StrokeDescription(p, 0, 50);
        GestureDescription g = new GestureDescription.Builder()
                .addStroke(stroke).build();

        if (Looper.myLooper() == Looper.getMainLooper()) {
            boolean accepted = s.dispatchGesture(g, null, null);
            if (accepted) {
                count++;
                last = "gesture";
                lastDetail = "gesture(" + x + "," + y + ")";
            }
            return accepted;
        }

        final CountDownLatch latch = new CountDownLatch(1);
        final boolean[] completed = {false};
        final boolean[] cancelled = {false};
        boolean accepted = s.dispatchGesture(g, new GestureResultCallback() {
            @Override
            public void onCompleted(GestureDescription gestureDescription) {
                completed[0] = true;
                latch.countDown();
            }

            @Override
            public void onCancelled(GestureDescription gestureDescription) {
                cancelled[0] = true;
                latch.countDown();
            }
        }, MAIN_HANDLER);

        if (!accepted) {
            lastDetail = "dispatch_rejected(" + x + "," + y + ")";
            return false;
        }
        try {
            latch.await(600, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {}

        if (cancelled[0]) {
            last = "cancelled";
            lastDetail = "gesture_cancelled(" + x + "," + y + ")";
            return false;
        }
        count++;
        last = "gesture";
        lastDetail = completed[0]
                ? "gesture(" + x + "," + y + ") ok"
                : "gesture(" + x + "," + y + ") queued";
        return true;
    }

    @Override
    public void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        BotLog.log(BotLog.Level.INFO, "TAP", "Accessibility service connected");
    }

    @Override
    public void onDestroy() {
        if (instance == this) instance = null;
        BotLog.log(BotLog.Level.WARN, "TAP", "Accessibility service disconnected");
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {}

    @Override
    public void onInterrupt() {
        BotLog.log(BotLog.Level.WARN, "TAP", "Accessibility service interrupted");
    }
}
