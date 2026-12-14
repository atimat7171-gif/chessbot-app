package com.antigem.chessbot;

import java.util.Random;

public class TestHumanPlay {
    private static int checks;

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
        checks++;
    }

    private static Stockfish.Result line(String move, String type, int cp, int depth, String bound) {
        return new Stockfish.Result(move, null, depth, depth, type, cp, bound,
                100, 1000, 100, move, false, false, null);
    }

    private static Stockfish.Result cp(String move, int cp) {
        return line(move, "cp", cp, 12, "");
    }

    private static void onlyBest(char[][] board, Stockfish.Result best, Stockfish.Result alt) {
        Random rng = new Random(27);
        Stockfish.Result[] lines = {best, alt};
        for (int i = 0; i < 300; i++) {
            if (HumanPlay.choose(lines, board, true, rng).move != best)
                throw new AssertionError("Unexpected variation " + alt.bestMove);
        }
        checks++;
    }

    public static void main(String[] args) throws Exception {
        char[][] board = ChessLogic.standardStartBoard();
        Stockfish.Result best = cp("e2e4", 30);
        onlyBest(board, best, cp("a2a3", -36));
        onlyBest(board, best, cp("a7a6", 30));
        onlyBest(board, best, cp("e2e9", 30));
        onlyBest(board, best, cp("b1d2", 30));
        onlyBest(board, best, cp("d2d4", 31));
        onlyBest(board, best, line("d2d4", "cp", 25, 11, ""));
        onlyBest(board, best, line("d2d4", "cp", 25, 12, "upperbound"));
        onlyBest(board, best, line("d2d4", "mate", 12, 12, ""));
        onlyBest(board, line("e2e4", "mate", 3, 12, ""), cp("d2d4", 0));
        onlyBest(board, cp("e2e4", -60), cp("d2d4", -66));
        onlyBest(board, line("e2e4", "cp", 30, 5, ""), line("d2d4", "cp", 29, 5, ""));
        char[][] check = ChessLogic.standardStartBoard();
        check[6][4] = 'r';
        onlyBest(check, cp("e1e2", 30), cp("d1e2", 28));
        char[][] promotion = ChessLogic.standardStartBoard();
        promotion[1][0] = 'P';
        promotion[0][0] = '.';
        onlyBest(promotion, cp("a7a8q", 30), cp("d2d4", 25));

        Random rng = new Random(10);
        Stockfish.Result[] lines = {best, cp("g1f3", 23), cp("c2c4", -10), cp("h2h4", -100)};
        int top = 0, close = 0, slips = 0;
        for (int i = 0; i < 10000; i++) {
            Stockfish.Result pick = HumanPlay.choose(lines, board, true, rng).move;
            if (pick == best) top++;
            else if (pick == lines[1]) close++;
            else if (pick == lines[2]) slips++;
            else throw new AssertionError("Unbounded mistake");
        }
        System.out.println("Synthetic sample: best=" + top + " close=" + close + " slips=" + slips);
        check(top > 6500 && close > 1000 && slips > 650 && slips < 950, "selection distribution");
        Stockfish sf = new Stockfish(args[0]);
        try {
            String fen = ChessLogic.buildFen(board, true, new ChessLogic.CastlingRights(), "-", 0, 1);
            Stockfish.Result[] options = sf.searchLines(fen, 900, true);
            // An interrupted batch can legitimately have just one exact score.
            for (int attempt = 0; attempt < 5 && options.length == 1; attempt++) {
                options = sf.searchLines(fen, 500, true);
            }
            check(options.length > 1 && options.length <= 4, "live MultiPV");
            for (Stockfish.Result option : options) {
                System.out.println(option.bestMove + " " + option.formatScore() + " d" + option.depth);
                check(option.pv.startsWith(option.bestMove) && option.depth == options[0].depth,
                        "coherent PV, depth and move");
            }
            Stockfish.Result single = sf.search(fen, 400);
            check(single.pv.startsWith(single.bestMove), "back to single PV");
            Stockfish.Result mate = sf.searchLines("7k/6Q1/6K1/8/8/8/8/8 b - - 0 1", 200, true)[0];
            check(mate.noLegalMoves, "no move in mate");
            char[][] black = ChessLogic.applyMove(board, "e2e4");
            String blackFen = ChessLogic.buildFen(black, false, new ChessLogic.CastlingRights(), "e3", 0, 1);
            HumanPlay.Decision d = HumanPlay.search(sf, blackFen, 700, black, false, true);
            check(ChessLogic.canOriginateMove(black, d.move.bestMove, false), "black decision");
        } finally {
            sf.close();
        }
        System.out.println("Human Play: " + checks + " checks passed");
    }
}
