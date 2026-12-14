package com.antigem.chessbot;

import java.util.Random;

/** Strong, fallible play based on the current engine's scored variations. */
final class HumanPlay {
    static final String PREFS = "play";
    static final String ENABLED = "human";
    private static final int CLOSE_CP = 22;
    private static final int SLIP_CP = 65;

    static final class Decision {
        final Stockfish.Result move;
        final String description;

        Decision(Stockfish.Result move, String description) {
            this.move = move;
            this.description = description;
        }
    }

    static Decision search(Stockfish engine, String fen, long ms, char[][] board,
                           boolean white, boolean human) {
        // In check we want maximum single-line search depth.
        boolean vary = human && !ChessLogic.inCheck(board, white);
        Stockfish.Result[] lines = engine.searchLines(fen, ms, vary);
        if (!human) return new Decision(lines[0], "Engine  ·  Best line");
        return choose(lines, board, white, java.util.concurrent.ThreadLocalRandom.current());
    }

    static Decision choose(Stockfish.Result[] lines, char[][] board, boolean white, Random rng) {
        Stockfish.Result best = lines[0];
        Decision keep = new Decision(best, "Human  ·  Best line");
        if (lines.length < 2 || best.error != null || !"cp".equals(best.scoreType)
                || !best.scoreBound.isEmpty() || best.depth < 7 || best.scoreValue < -100
                || !ChessLogic.canOriginateMove(board, best.bestMove, white)
                || best.bestMove.length() == 5 || ChessLogic.inCheck(board, white)) return keep;

        // Keep forcing checks precise. In close positions allow a rare, bounded inaccuracy.
        if (ChessLogic.inCheck(ChessLogic.applyMove(board, best.bestMove), !white)) return keep;
        boolean slip = rng.nextDouble() < 0.08;
        double[] weights = new double[lines.length];
        double total = 0;
        for (int i = 0; i < lines.length; i++) {
            Stockfish.Result line = lines[i];
            String mv = line.bestMove;
            if (line.depth != best.depth || !"cp".equals(line.scoreType)
                    || !line.scoreBound.isEmpty() || !ChessLogic.canOriginateMove(board, mv, white)
                    || mv.length() != 4) continue;
            int loss = best.scoreValue - line.scoreValue;
            if (loss < 0 || loss > SLIP_CP || slip != (loss > CLOSE_CP)) continue;
            if (i > 0 && (line.scoreValue < -65 || ChessLogic.inCheck(
                    ChessLogic.applyMove(board, mv), white))) continue;
            double weight = Math.exp(-loss / (slip ? 30.0 : 14.0));
            weights[i] = weight * (i == 0 ? 2.8 : 1.0) * preference(board, mv, white);
            total += weights[i];
        }
        if (total == 0) return keep;
        double draw = rng.nextDouble() * total;
        for (int i = 0; i < lines.length; i++) {
            draw -= weights[i];
            if (draw >= 0) continue;
            if (i == 0) return keep;
            Stockfish.Result pick = lines[i];
            return new Decision(pick, "Human  ·  " + (slip ? "Inaccuracy" : "Alternative")
                    + "  ·  " + (best.scoreValue - pick.scoreValue) + " cp behind " + best.bestMove);
        }
        return keep;
    }

    private static double preference(char[][] board, String mv, boolean white) {
        int row = '8' - mv.charAt(1);
        char piece = Character.toLowerCase(board[row][mv.charAt(0) - 'a']);
        if (piece == 'k' && ChessLogic.isCastlingMove(mv)) return 1.7;
        if ((piece == 'b' || piece == 'n') && row == (white ? 7 : 0)) return 1.45;
        if (piece == 'p' && "de".indexOf(mv.charAt(2)) >= 0
                && "45".indexOf(mv.charAt(3)) >= 0) return 1.35;
        return 1;
    }
}
