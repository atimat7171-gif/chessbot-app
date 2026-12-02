package com.antigem.chessbot;

import java.util.Arrays;

/**
 * Pure-Java chess state helpers: board validation, check detection,
 * FEN construction, UCI move application, and position transition analysis.
 */
public final class ChessLogic {
    private static final String VALID_PIECES = "PNBRQKpnbrqk.";
    private static final String START_ROWS[] = {
            "rnbqkbnr", "pppppppp", "........", "........",
            "........", "........", "PPPPPPPP", "RNBQKBNR"
    };

    private ChessLogic() {}

    /** Tracks remaining castling availability across a game. */
    public static final class CastlingRights {
        public boolean whiteKing = true;
        public boolean whiteQueen = true;
        public boolean blackKing = true;
        public boolean blackQueen = true;

        public void reset() {
            whiteKing = true;
            whiteQueen = true;
            blackKing = true;
            blackQueen = true;
        }

        /** Updates rights based on pieces currently sitting on home squares. */
        public void observeBoard(char[][] b) {
            if (b[7][4] != 'K') { whiteKing = false; whiteQueen = false; }
            if (b[7][7] != 'R') whiteKing = false;
            if (b[7][0] != 'R') whiteQueen = false;
            if (b[0][4] != 'k') { blackKing = false; blackQueen = false; }
            if (b[0][7] != 'r') blackKing = false;
            if (b[0][0] != 'r') blackQueen = false;
        }

        /** Revokes the specific castling right matching a rejected UCI castling move. */
        public boolean revokeMove(String mv) {
            if ("e1g1".equals(mv) && whiteKing) { whiteKing = false; return true; }
            if ("e1c1".equals(mv) && whiteQueen) { whiteQueen = false; return true; }
            if ("e8g8".equals(mv) && blackKing) { blackKing = false; return true; }
            if ("e8c8".equals(mv) && blackQueen) { blackQueen = false; return true; }
            return false;
        }

        public String toFenString(char[][] b) {
            StringBuilder sb = new StringBuilder(4);
            if (whiteKing && b[7][4] == 'K' && b[7][7] == 'R') sb.append('K');
            if (whiteQueen && b[7][4] == 'K' && b[7][0] == 'R') sb.append('Q');
            if (blackKing && b[0][4] == 'k' && b[0][7] == 'r') sb.append('k');
            if (blackQueen && b[0][4] == 'k' && b[0][0] == 'r') sb.append('q');
            return sb.length() == 0 ? "-" : sb.toString();
        }
    }

    public enum TransitionKind {
        CONFIRMED_EXACT,
        CONFIRMED_WITH_REPLY,
        OTHER_OWN_MOVE,
        OPPONENT_MOVED,
        OWN_MOVE_OBSERVED,
        UNEXPECTED_CHANGE,
        BOARD_JUMP
    }

    public static final class Transition {
        public final TransitionKind kind;
        public final String summary;

        public Transition(TransitionKind kind, String summary) {
            this.kind = kind;
            this.summary = summary;
        }
    }

    public static boolean isCastlingMove(String mv) {
        return "e1g1".equals(mv) || "e1c1".equals(mv)
                || "e8g8".equals(mv) || "e8c8".equals(mv);
    }

    public static boolean validUciMove(String mv) {
        if (mv == null || (mv.length() != 4 && mv.length() != 5)) return false;
        char ff = mv.charAt(0), fr = mv.charAt(1), tf = mv.charAt(2), tr = mv.charAt(3);
        if (ff < 'a' || ff > 'h' || tf < 'a' || tf > 'h'
                || fr < '1' || fr > '8' || tr < '1' || tr > '8') return false;
        if (ff == tf && fr == tr) return false;
        return mv.length() == 4 || "qrbn".indexOf(Character.toLowerCase(mv.charAt(4))) >= 0;
    }

    /** Returns null if the board looks plausible, or a diagnostic reason otherwise. */
    public static String sanity(char[][] b) {
        if (b == null || b.length != 8) return "invalid dimensions";
        int wK = 0, bK = 0, wP = 0, bP = 0, wAll = 0, bAll = 0;
        int wkR = -1, wkC = -1, bkR = -1, bkC = -1;
        for (int r = 0; r < 8; r++) {
            if (b[r] == null || b[r].length != 8) return "invalid row " + r;
            for (int c = 0; c < 8; c++) {
                char ch = b[r][c];
                if (VALID_PIECES.indexOf(ch) < 0) return "bad char '" + ch + "'";
                if (ch == '.') continue;
                boolean white = Character.isUpperCase(ch);
                if (white) wAll++; else bAll++;
                switch (Character.toLowerCase(ch)) {
                    case 'k':
                        if (white) { wK++; wkR = r; wkC = c; }
                        else { bK++; bkR = r; bkC = c; }
                        break;
                    case 'p':
                        if (white) wP++; else bP++;
                        if (r == 0 || r == 7) return "pawn on back rank";
                        break;
                    default: break;
                }
            }
        }
        if (wK != 1) return "white kings " + wK;
        if (bK != 1) return "black kings " + bK;
        if (Math.abs(wkR - bkR) <= 1 && Math.abs(wkC - bkC) <= 1) return "adjacent kings";
        if (wP > 8) return "white pawns " + wP;
        if (bP > 8) return "black pawns " + bP;
        if (wAll > 16) return "white pieces " + wAll;
        if (bAll > 16) return "black pieces " + bAll;
        return null;
    }

    public static boolean isStandardStart(char[][] b) {
        if (b == null || b.length != 8) return false;
        for (int r = 0; r < 8; r++) {
            for (int c = 0; c < 8; c++) {
                if (b[r][c] != START_ROWS[r].charAt(c)) return false;
            }
        }
        return true;
    }

    public static char[][] standardStartBoard() {
        char[][] b = new char[8][8];
        for (int r = 0; r < 8; r++) {
            for (int c = 0; c < 8; c++) b[r][c] = START_ROWS[r].charAt(c);
        }
        return b;
    }

    /** Checks whether {@code mv} starts on a piece of {@code whiteToMove} and does not target own piece. */
    public static boolean canOriginateMove(char[][] b, String mv, boolean whiteToMove) {
        if (!validUciMove(mv)) return false;
        int fromRow = 7 - (mv.charAt(1) - '1'), fromCol = mv.charAt(0) - 'a';
        int toRow = 7 - (mv.charAt(3) - '1'), toCol = mv.charAt(2) - 'a';
        char src = b[fromRow][fromCol];
        if (src == '.') return false;
        if (Character.isUpperCase(src) != whiteToMove) return false;
        char dst = b[toRow][toCol];
        return dst == '.' || Character.isUpperCase(dst) != whiteToMove;
    }

    /** Returns true if the specified king is currently attacked. */
    public static boolean inCheck(char[][] b, boolean whiteKing) {
        char kingChar = whiteKing ? 'K' : 'k';
        int kr = -1, kc = -1;
        for (int r = 0; r < 8 && kr < 0; r++) {
            for (int c = 0; c < 8; c++) {
                if (b[r][c] == kingChar) { kr = r; kc = c; break; }
            }
        }
        if (kr < 0) return false;
        return isSquareAttacked(b, kr, kc, !whiteKing);
    }

    private static boolean isSquareAttacked(char[][] b, int tr, int tc, boolean byWhite) {
        // Pawn attacks: white pawns sit at higher row index (lower rank) attacking row - 1
        int pawnRow = byWhite ? tr + 1 : tr - 1;
        char pawn = byWhite ? 'P' : 'p';
        if (pawnRow >= 0 && pawnRow < 8) {
            if (tc - 1 >= 0 && b[pawnRow][tc - 1] == pawn) return true;
            if (tc + 1 < 8 && b[pawnRow][tc + 1] == pawn) return true;
        }
        // Knight attacks
        char knight = byWhite ? 'N' : 'n';
        int[][] knD = {{-2,-1},{-2,1},{-1,-2},{-1,2},{1,-2},{1,2},{2,-1},{2,1}};
        for (int[] d : knD) {
            int nr = tr + d[0], nc = tc + d[1];
            if (nr >= 0 && nr < 8 && nc >= 0 && nc < 8 && b[nr][nc] == knight) return true;
        }
        // King attacks
        char king = byWhite ? 'K' : 'k';
        for (int dr = -1; dr <= 1; dr++) {
            for (int dc = -1; dc <= 1; dc++) {
                if (dr == 0 && dc == 0) continue;
                int nr = tr + dr, nc = tc + dc;
                if (nr >= 0 && nr < 8 && nc >= 0 && nc < 8 && b[nr][nc] == king) return true;
            }
        }
        // Orthogonal rays (rook/queen)
        char rook = byWhite ? 'R' : 'r', queen = byWhite ? 'Q' : 'q';
        int[][] orth = {{-1,0},{1,0},{0,-1},{0,1}};
        if (rayAttacked(b, tr, tc, orth, rook, queen)) return true;
        // Diagonal rays (bishop/queen)
        char bishop = byWhite ? 'B' : 'b';
        int[][] diag = {{-1,-1},{-1,1},{1,-1},{1,1}};
        return rayAttacked(b, tr, tc, diag, bishop, queen);
    }

    private static boolean rayAttacked(char[][] b, int tr, int tc, int[][] dirs, char p1, char p2) {
        for (int[] d : dirs) {
            int r = tr + d[0], c = tc + d[1];
            while (r >= 0 && r < 8 && c >= 0 && c < 8) {
                char ch = b[r][c];
                if (ch != '.') {
                    if (ch == p1 || ch == p2) return true;
                    break;
                }
                r += d[0];
                c += d[1];
            }
        }
        return false;
    }

    /** Applies a UCI move to a copy of {@code before}, handling castling, en passant, and promotion. */
    public static char[][] applyMove(char[][] before, String mv) {
        char[][] out = copy(before);
        if (!validUciMove(mv)) return out;
        int fc = mv.charAt(0) - 'a', fr = 7 - (mv.charAt(1) - '1');
        int tc = mv.charAt(2) - 'a', tr = 7 - (mv.charAt(3) - '1');
        char piece = out[fr][fc];
        if (piece == '.') return out;

        // En passant: pawn moves diagonally into an empty square
        if (Character.toLowerCase(piece) == 'p' && fc != tc && out[tr][tc] == '.') {
            out[fr][tc] = '.';
        }
        // Castling: king moves two files horizontally
        if (Character.toLowerCase(piece) == 'k' && Math.abs(tc - fc) == 2 && fr == tr) {
            if (tc == 6) { out[tr][5] = out[tr][7]; out[tr][7] = '.'; }
            else if (tc == 2) { out[tr][3] = out[tr][0]; out[tr][0] = '.'; }
        }

        out[fr][fc] = '.';
        if (mv.length() == 5) {
            char promo = mv.charAt(4);
            out[tr][tc] = Character.isUpperCase(piece)
                    ? Character.toUpperCase(promo) : Character.toLowerCase(promo);
        } else {
            out[tr][tc] = piece;
        }
        return out;
    }

    /** Detects an en passant target square if a single double-pawn push occurred from before to after. */
    public static String detectEnPassant(char[][] before, char[][] after, boolean moverWhite) {
        if (before == null || after == null) return "-";
        char pawn = moverWhite ? 'P' : 'p';
        int startRow = moverWhite ? 6 : 1;
        int endRow = moverWhite ? 4 : 3;
        int epRow = moverWhite ? 5 : 2;
        int foundCol = -1;
        int diffs = 0;
        for (int r = 0; r < 8; r++) {
            for (int c = 0; c < 8; c++) {
                if (before[r][c] == after[r][c]) continue;
                diffs++;
                if (r == startRow && before[r][c] == pawn && after[r][c] == '.') {
                    foundCol = c;
                }
            }
        }
        if (diffs == 2 && foundCol >= 0
                && before[endRow][foundCol] == '.' && after[endRow][foundCol] == pawn
                && before[epRow][foundCol] == '.' && after[epRow][foundCol] == '.') {
            return "" + (char) ('a' + foundCol) + (char) ('1' + (7 - epRow));
        }
        return "-";
    }

    /** Classifies a settled board transition against the previous stable and expected boards. */
    public static Transition classifyTransition(char[][] stable, char[][] expectedAfterPending,
                                              char[][] cur, boolean myColorWhite) {
        if (expectedAfterPending != null) {
            if (same(cur, expectedAfterPending)) {
                return new Transition(TransitionKind.CONFIRMED_EXACT, formatDiff(stable, cur));
            }
            DiffStats vsExpected = diffStats(expectedAfterPending, cur);
            if (vsExpected.changed >= 2 && vsExpected.changed <= 4
                    && hasColorVacated(expectedAfterPending, cur, !myColorWhite)) {
                return new Transition(TransitionKind.CONFIRMED_WITH_REPLY,
                        "reply: " + formatDiff(expectedAfterPending, cur));
            }
            DiffStats vsStable = diffStats(stable, cur);
            if (vsStable.changed >= 2 && vsStable.changed <= 4
                    && hasColorVacated(stable, cur, myColorWhite)
                    && !hasColorVacated(stable, cur, !myColorWhite)) {
                return new Transition(TransitionKind.OTHER_OWN_MOVE, formatDiff(stable, cur));
            }
            return new Transition(TransitionKind.UNEXPECTED_CHANGE, formatDiff(stable, cur));
        }

        DiffStats vsStable = diffStats(stable, cur);
        if (vsStable.changed >= 2 && vsStable.changed <= 4) {
            boolean oppVacated = hasColorVacated(stable, cur, !myColorWhite);
            boolean ownVacated = hasColorVacated(stable, cur, myColorWhite);
            if (oppVacated && !ownVacated) {
                return new Transition(TransitionKind.OPPONENT_MOVED, formatDiff(stable, cur));
            }
            if (ownVacated && !oppVacated) {
                return new Transition(TransitionKind.OWN_MOVE_OBSERVED, formatDiff(stable, cur));
            }
        }
        return new Transition(TransitionKind.BOARD_JUMP,
                vsStable.changed + " squares changed (" + formatDiff(stable, cur) + ")");
    }

    private static boolean hasColorVacated(char[][] before, char[][] after, boolean white) {
        for (int r = 0; r < 8; r++) {
            for (int c = 0; c < 8; c++) {
                char b = before[r][c];
                if (b != '.' && Character.isUpperCase(b) == white && after[r][c] != b) {
                    return true;
                }
            }
        }
        return false;
    }

    private static final class DiffStats {
        int changed;
    }

    private static DiffStats diffStats(char[][] a, char[][] b) {
        DiffStats s = new DiffStats();
        for (int r = 0; r < 8; r++) {
            for (int c = 0; c < 8; c++) {
                if (a[r][c] != b[r][c]) s.changed++;
            }
        }
        return s;
    }

    public static String buildFen(char[][] b, boolean whiteToMove, CastlingRights castling,
                                  String epSquare, int halfmove, int fullmove) {
        StringBuilder sb = new StringBuilder();
        for (int r = 0; r < 8; r++) {
            int empty = 0;
            for (int c = 0; c < 8; c++) {
                char ch = b[r][c];
                if (ch == '.') { empty++; continue; }
                if (empty > 0) { sb.append(empty); empty = 0; }
                sb.append(ch);
            }
            if (empty > 0) sb.append(empty);
            if (r < 7) sb.append('/');
        }
        String castle = castling != null ? castling.toFenString(b) : "-";
        String ep = (epSquare == null || epSquare.isEmpty()) ? "-" : epSquare;
        sb.append(whiteToMove ? " w " : " b ")
                .append(castle).append(' ')
                .append(ep).append(' ')
                .append(Math.max(0, halfmove)).append(' ')
                .append(Math.max(1, fullmove));
        return sb.toString();
    }

    public static String formatBoard(char[][] b) {
        if (b == null) return "(no board)";
        StringBuilder sb = new StringBuilder();
        for (int r = 0; r < 8; r++) {
            sb.append(8 - r).append(" | ");
            for (int c = 0; c < 8; c++) {
                sb.append(b[r][c]);
                if (c < 7) sb.append(' ');
            }
            sb.append('\n');
        }
        sb.append("  +----------------\n");
        sb.append("    a b c d e f g h");
        return sb.toString();
    }

    public static String formatDiff(char[][] a, char[][] b) {
        if (a == null || b == null) return "-";
        StringBuilder sb = new StringBuilder();
        int count = 0;
        for (int r = 0; r < 8; r++) {
            for (int c = 0; c < 8; c++) {
                if (a[r][c] != b[r][c]) {
                    if (count > 0) sb.append(' ');
                    if (count >= 6) { sb.append("..."); return sb.toString(); }
                    sb.append((char) ('a' + c)).append((char) ('1' + (7 - r)))
                            .append(':').append(a[r][c]).append("->").append(b[r][c]);
                    count++;
                }
            }
        }
        return count == 0 ? "none" : sb.toString();
    }

    public static char[][] copy(char[][] a) {
        if (a == null) return null;
        char[][] b = new char[8][8];
        for (int r = 0; r < 8; r++) b[r] = Arrays.copyOf(a[r], 8);
        return b;
    }

    public static boolean same(char[][] a, char[][] b) {
        if (a == null || b == null) return a == b;
        for (int r = 0; r < 8; r++) {
            if (!Arrays.equals(a[r], b[r])) return false;
        }
        return true;
    }
}
