package com.antigem.chessbot;

/** Run one local opening search with the same selector as the Android app. */
public final class Opening {
    public static void main(String[] args) throws Exception {
        if (args.length != 2 || !("human".equals(args[1]) || "engine".equals(args[1]))) {
            throw new IllegalArgumentException("Usage: Opening <stockfish-path> human|engine");
        }
        char[][] board = ChessLogic.standardStartBoard();
        String fen = ChessLogic.buildFen(board, true, new ChessLogic.CastlingRights(), "-", 0, 1);
        Stockfish engine = new Stockfish(args[0]);
        try {
            HumanPlay.Decision decision = HumanPlay.search(
                    engine, fen, 700L, board, true, "human".equals(args[1]));
            Stockfish.Result result = decision.move;
            if (result.engineDead || !ChessLogic.canOriginateMove(board, result.bestMove, true)) {
                throw new IllegalStateException("Opening search failed: " + result.error);
            }
            System.out.println(decision.description);
            System.out.println(result.bestMove + "  " + result.formatScore() + "  depth " + result.depth);
            System.out.println("PV  " + result.pv);
        } finally {
            engine.close();
        }
    }
}
