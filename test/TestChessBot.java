import com.antigem.chessbot.BotLog;
import com.antigem.chessbot.ChessLogic;
import com.antigem.chessbot.Stockfish;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * JVM unit & Stockfish integration test suite for ChessLogic, BotLog, and Stockfish.
 * Usage: java -cp build/test-classes test.TestChessBot ./lib/arm64-v8a/libstockfish.so
 */
public class TestChessBot {
    private static int passed;
    private static int failed;

    private static void check(boolean cond, String name) {
        if (cond) {
            passed++;
        } else {
            failed++;
            System.err.println("FAIL: " + name);
        }
    }

    private static void eq(Object actual, Object expected, String name) {
        boolean ok = expected == null ? actual == null : expected.equals(actual);
        if (!ok) {
            System.err.println("FAIL: " + name + " | expected=" + expected + " actual=" + actual);
            failed++;
        } else {
            passed++;
        }
    }

    private static char[][] boardFromRows(String... rows) {
        char[][] b = new char[8][8];
        for (int r = 0; r < 8; r++) b[r] = rows[r].toCharArray();
        return b;
    }

    public static void main(String[] args) throws Exception {
        testSanity();
        testInCheck();
        testApplyMoveAndEp();
        testCastlingAndFen();
        testTransitions();
        testFormatting();
        testBotLog();

        String sfPath = args.length > 0 ? args[0] : "./lib/arm64-v8a/libstockfish.so";
        testStockfish(sfPath);

        System.out.println("TestChessBot: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    private static void testSanity() {
        char[][] start = ChessLogic.standardStartBoard();
        eq(ChessLogic.sanity(start), null, "startpos sanity");
        check(ChessLogic.isStandardStart(start), "isStandardStart true");

        char[][] noWk = ChessLogic.copy(start);
        noWk[7][4] = '.';
        check(ChessLogic.sanity(noWk) != null, "missing white king rejected");

        char[][] adjKings = boardFromRows(
                "........", "........", "........", "....k...",
                "....K...", "........", "........", "........");
        eq(ChessLogic.sanity(adjKings), "adjacent kings", "adjacent kings rejected");

        char[][] backPawn = boardFromRows(
                "....k..P", "........", "........", "........",
                "........", "........", "........", "....K...");
        eq(ChessLogic.sanity(backPawn), "pawn on back rank", "pawn on back rank rejected");

        char[][] ninePawns = boardFromRows(
                "....k...", "........", "........", "........",
                "PPPPPPPP", "....P...", "........", "....K...");
        eq(ChessLogic.sanity(ninePawns), "white pawns 9", "nine pawns rejected");
    }

    private static void testInCheck() {
        char[][] rookCheck = boardFromRows(
                "....k...", "........", "........", "........",
                "....R...", "........", "........", "....K...");
        check(ChessLogic.inCheck(rookCheck, false), "black king in rook check");
        check(!ChessLogic.inCheck(rookCheck, true), "white king not in check");

        char[][] blocked = boardFromRows(
                "....k...", "....p...", "........", "........",
                "....R...", "........", "........", "....K...");
        check(!ChessLogic.inCheck(blocked, false), "blocked rook ray is not check");

        char[][] knightCheck = boardFromRows(
                "....k...", "........", ".....N..", "........",
                "........", "........", "........", "....K...");
        check(ChessLogic.inCheck(knightCheck, false), "knight check detected");

        char[][] pawnCheck = boardFromRows(
                "........", "........", "........", "........",
                "....k...", "...P....", "........", "....K...");
        check(ChessLogic.inCheck(pawnCheck, false), "white pawn check detected");

        char[][] blackPawnCheck = boardFromRows(
                "....k...", "........", "........", "........",
                "........", ".....p..", "....K...", "........");
        check(ChessLogic.inCheck(blackPawnCheck, true), "black pawn check detected");
    }

    private static void testApplyMoveAndEp() {
        char[][] start = ChessLogic.standardStartBoard();
        char[][] afterE4 = ChessLogic.applyMove(start, "e2e4");
        eq(afterE4[6][4], '.', "e2 vacated after e2e4");
        eq(afterE4[4][4], 'P', "e4 occupied after e2e4");
        eq(ChessLogic.detectEnPassant(start, afterE4, true), "e3", "white double push ep=e3");

        char[][] beforeEp = boardFromRows(
                "....k...", "........", "........", "...pP...",
                "........", "........", "........", "....K...");
        char[][] afterEp = ChessLogic.applyMove(beforeEp, "e5d6");
        eq(afterEp[3][4], '.', "e5 vacated");
        eq(afterEp[3][3], '.', "d5 pawn removed by en passant");
        eq(afterEp[2][3], 'P', "d6 occupied by white pawn");

        char[][] beforePromo = boardFromRows(
                "....k...", "P.......", "........", "........",
                "........", "........", "........", "....K...");
        char[][] afterPromo = ChessLogic.applyMove(beforePromo, "a7a8q");
        eq(afterPromo[0][0], 'Q', "promoted to white queen");
        eq(afterPromo[1][0], '.', "a7 vacated after promo");

        check(ChessLogic.canOriginateMove(start, "e2e4", true), "white owns e2 pawn");
        check(!ChessLogic.canOriginateMove(start, "e7e5", true), "white cannot move black pawn");
        check(!ChessLogic.canOriginateMove(start, "e1e2", true), "cannot capture own pawn");
    }

    private static void testCastlingAndFen() {
        char[][] b = boardFromRows(
                "r...k..r", "........", "........", "........",
                "........", "........", "........", "R...K..R");
        ChessLogic.CastlingRights cr = new ChessLogic.CastlingRights();
        cr.observeBoard(b);
        eq(cr.toFenString(b), "KQkq", "all castling rights intact");

        char[][] afterCastle = ChessLogic.applyMove(b, "e1g1");
        eq(afterCastle[7][6], 'K', "white king on g1");
        eq(afterCastle[7][5], 'R', "white rook on f1");
        eq(afterCastle[7][4], '.', "e1 empty");
        eq(afterCastle[7][7], '.', "h1 empty");

        check(cr.revokeMove("e1g1"), "revoke e1g1 returns true");
        eq(cr.toFenString(b), "Qkq", "K removed after revoke");

        String fen = ChessLogic.buildFen(b, true, cr, "-", 0, 12);
        eq(fen, "r3k2r/8/8/8/8/8/8/R3K2R w Qkq - 0 12", "FEN formatting");
    }

    private static void testTransitions() {
        char[][] start = ChessLogic.standardStartBoard();
        char[][] afterE4 = ChessLogic.applyMove(start, "e2e4");
        char[][] afterE4E5 = ChessLogic.applyMove(afterE4, "e7e5");

        ChessLogic.Transition t1 = ChessLogic.classifyTransition(start, afterE4, afterE4, true);
        eq(t1.kind, ChessLogic.TransitionKind.CONFIRMED_EXACT, "exact move confirmation");

        ChessLogic.Transition t2 = ChessLogic.classifyTransition(start, afterE4, afterE4E5, true);
        eq(t2.kind, ChessLogic.TransitionKind.CONFIRMED_WITH_REPLY, "confirmed with instant reply");

        char[][] afterD4 = ChessLogic.applyMove(start, "d2d4");
        ChessLogic.Transition t3 = ChessLogic.classifyTransition(start, afterE4, afterD4, true);
        eq(t3.kind, ChessLogic.TransitionKind.OTHER_OWN_MOVE, "manual own move detected");

        ChessLogic.Transition t4 = ChessLogic.classifyTransition(afterE4, null, afterE4E5, true);
        eq(t4.kind, ChessLogic.TransitionKind.OPPONENT_MOVED, "opponent moved when idle");

        // Capture onto our destination square right after our move (Qxh7 followed by Kxh7)
        char[][] beforeQxh7 = boardFromRows(
                "......k.", ".......p", "........", "........",
                "........", "...Q....", "........", "....K...");
        char[][] afterQxh7 = ChessLogic.applyMove(beforeQxh7, "d3h7");
        char[][] afterKxh7 = ChessLogic.applyMove(afterQxh7, "g8h7");
        ChessLogic.Transition tCaptureReply = ChessLogic.classifyTransition(
                beforeQxh7, afterQxh7, afterKxh7, true);
        eq(tCaptureReply.kind, ChessLogic.TransitionKind.CONFIRMED_WITH_REPLY,
                "confirmed when opponent captures onto our target square");

        char[][] jumped = boardFromRows(
                "....k...", "........", "...q....", "........",
                "........", "...Q....", "........", "....K...");
        ChessLogic.Transition t5 = ChessLogic.classifyTransition(start, afterE4, jumped, true);
        eq(t5.kind, ChessLogic.TransitionKind.UNEXPECTED_CHANGE, "unexpected board change");
    }

    private static void testFormatting() {
        char[][] start = ChessLogic.standardStartBoard();
        String ascii = ChessLogic.formatBoard(start);
        check(ascii.contains("8 | r n b q k b n r"), "ASCII rank 8");
        check(ascii.contains("a b c d e f g h"), "ASCII file labels");
        String diff = ChessLogic.formatDiff(start, ChessLogic.applyMove(start, "e2e4"));
        check(diff.contains("e2:P->.") && diff.contains("e4:.->P"), "diff string");
    }

    private static void testBotLog() {
        BotLog.clearLogs();
        final AtomicInteger hits = new AtomicInteger();
        BotLog.Listener listener = new BotLog.Listener() {
            @Override public void onBotLogUpdated() { hits.incrementAndGet(); }
        };
        BotLog.addListener(listener);

        BotLog.logOnChange("k", BotLog.Level.INFO, "TEST", "same msg");
        BotLog.logOnChange("k", BotLog.Level.INFO, "TEST", "same msg");
        BotLog.logOnChange("k", BotLog.Level.INFO, "TEST", "changed msg");
        List<BotLog.Entry> entries = BotLog.getEntries();
        eq(entries.size(), 2, "logOnChange deduplicated identical message");

        BotLog.updateState(new BotLog.StateMutator() {
            @Override public void apply(BotLog.State s) {
                s.botState = "THINKING";
                s.fen = "test-fen";
            }
        });
        eq(BotLog.getState().botState, "THINKING", "state snapshot updated");
        check(hits.get() >= 3, "listener notified");

        BotLog.removeListener(listener);
        for (int i = 0; i < BotLog.MAX_ENTRIES + 40; i++) {
            BotLog.log(BotLog.Level.INFO, "RING", "entry " + i);
        }
        eq(BotLog.getEntries().size(), BotLog.MAX_ENTRIES, "ring buffer capped at MAX_ENTRIES");
        BotLog.clearLogs();
        eq(BotLog.getEntries().size(), 0, "clearLogs empties entries");
    }

    private static void testStockfish(String path) throws Exception {
        Stockfish sf = new Stockfish(path);
        check(sf.isAlive(), "Stockfish alive after init");

        Stockfish.Result startRes = sf.search("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1", 200L);
        check(!startRes.engineDead, "startpos search alive");
        check(!startRes.noLegalMoves, "startpos has legal moves");
        check(ChessLogic.validUciMove(startRes.bestMove), "startpos valid bestmove: " + startRes.bestMove);
        check(startRes.depth >= 1, "startpos depth >= 1");
        check(startRes.nodes > 0, "startpos nodes > 0");
        check(startRes.scoreType != null, "startpos scoreType present");
        check(!startRes.pv.isEmpty(), "startpos pv non-empty");

        String compatMove = sf.best("r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1", 150L);
        check(ChessLogic.validUciMove(compatMove), "compat best() works: " + compatMove);

        Stockfish.Result mateRes = sf.search("7k/6Q1/6K1/8/8/8/8/8 b - - 0 1", 150L);
        check(!mateRes.engineDead, "checkmate does not crash engine");
        check(mateRes.noLegalMoves, "checkmate sets noLegalMoves");
        eq(mateRes.bestMove, null, "checkmate bestMove null");
        eq(mateRes.formatScore(), "M0", "checkmate score M0");

        Stockfish.Result staleRes = sf.search("7k/5Q2/6K1/8/8/8/8/8 b - - 0 1", 150L);
        check(!staleRes.engineDead, "stalemate does not crash engine");
        check(staleRes.noLegalMoves, "stalemate sets noLegalMoves");
        eq(staleRes.bestMove, null, "stalemate bestMove null");

        check(sf.newGame(), "ucinewgame succeeds");
        check(sf.isAlive(), "still alive after newGame");

        // Trigger CRITICAL ERROR recovery test
        Stockfish.Result badRes = sf.search("8/8/8/8/8/8/8/8 w - - 0 1", 150L);
        check(badRes.engineDead, "invalid FEN marks engineDead");
        check(badRes.error != null && !badRes.error.isEmpty(), "invalid FEN captures error: " + badRes.error);
        check(!sf.isAlive(), "dead engine reports isAlive() == false");
        sf.close();

        // Confirm clean recovery by creating a fresh instance
        Stockfish recovered = new Stockfish(path);
        check(recovered.isAlive(), "fresh Stockfish restarts cleanly");
        recovered.close();
        check(!recovered.isAlive(), "closed Stockfish reports not alive");
    }
}
