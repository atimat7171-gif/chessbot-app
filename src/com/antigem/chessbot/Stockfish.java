package com.antigem.chessbot;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.Locale;
import java.util.Timer;
import java.util.TimerTask;

/** UCI client around the bundled Stockfish binary with structured search results and recovery. */
public class Stockfish {
    private final Process proc;
    private final BufferedReader in;
    private final BufferedWriter out;
    private final Timer watchdog = new Timer("stockfish-watchdog", true);
    private volatile boolean closed;

    /** Structured UCI search output for display, logging, and error recovery. */
    public static final class Result {
        public final String bestMove;
        public final String ponder;
        public final int depth;
        public final int seldepth;
        public final String scoreType;
        public final int scoreValue;
        public final String scoreBound;
        public final long nodes;
        public final long nps;
        public final long timeMs;
        public final String pv;
        public final boolean noLegalMoves;
        public final boolean engineDead;
        public final String error;

        Result(String bestMove, String ponder, int depth, int seldepth,
               String scoreType, int scoreValue, String scoreBound,
               long nodes, long nps, long timeMs, String pv,
               boolean noLegalMoves, boolean engineDead, String error) {
            this.bestMove = bestMove;
            this.ponder = ponder;
            this.depth = depth;
            this.seldepth = seldepth;
            this.scoreType = scoreType;
            this.scoreValue = scoreValue;
            this.scoreBound = scoreBound;
            this.nodes = nodes;
            this.nps = nps;
            this.timeMs = timeMs;
            this.pv = pv;
            this.noLegalMoves = noLegalMoves;
            this.engineDead = engineDead;
            this.error = error;
        }

        public String formatScore() {
            if (scoreType == null) return "-";
            String prefix = "";
            if ("lowerbound".equals(scoreBound)) prefix = ">=";
            else if ("upperbound".equals(scoreBound)) prefix = "<=";
            if ("mate".equals(scoreType)) {
                if (scoreValue == 0) return "M0";
                return prefix + (scoreValue > 0 ? "M" : "-M") + Math.abs(scoreValue);
            }
            if ("cp".equals(scoreType)) {
                return prefix + String.format(Locale.US, "%+.2f", scoreValue / 100.0);
            }
            return "-";
        }
    }

    public Stockfish(String path) throws IOException {
        proc = new ProcessBuilder(path).redirectErrorStream(true).start();
        in = new BufferedReader(new InputStreamReader(proc.getInputStream()));
        out = new BufferedWriter(new OutputStreamWriter(proc.getOutputStream()));

        TimerTask initWatch = scheduleWatchdog(6000L, null);
        try {
            send("uci");
            send("setoption name Threads value 2");
            send("setoption name Hash value 64");
            send("isready");
            String line;
            boolean ready = false;
            StringBuilder diag = new StringBuilder();
            while ((line = in.readLine()) != null) {
                if (line.trim().equals("readyok")) {
                    ready = true;
                    break;
                }
                if (diag.length() < 400) {
                    if (diag.length() > 0) diag.append(" | ");
                    diag.append(line.trim());
                }
            }
            if (!ready) {
                close();
                throw new IOException("Stockfish exited before readyok: " + diag);
            }
        } catch (IOException e) {
            close();
            throw e;
        } finally {
            initWatch.cancel();
        }
    }

    private void send(String cmd) throws IOException {
        out.write(cmd);
        out.write("\n");
        out.flush();
    }

    public boolean isAlive() {
        return !closed && proc != null && proc.isAlive();
    }

    /** Backwards-compatible helper returning only the best UCI move string. */
    public synchronized String best(String fen, long movetime) {
        return search(fen, movetime).bestMove;
    }

    public synchronized boolean newGame() {
        if (!isAlive()) return false;
        TimerTask task = scheduleWatchdog(3000L, null);
        try {
            send("ucinewgame");
            send("isready");
            String line;
            while ((line = in.readLine()) != null) {
                if (line.trim().equals("readyok")) return true;
            }
        } catch (IOException ignored) {
        } finally {
            task.cancel();
        }
        return false;
    }

    public synchronized Result search(String fen, long movetime) {
        if (!isAlive()) {
            return deadResult("engine process not running");
        }
        long clampedMove = Math.max(50L, movetime);
        final boolean[] timedOut = {false};
        TimerTask watch = scheduleWatchdog(Math.max(4000L, clampedMove + 5000L), timedOut);

        int depth = 0, seldepth = 0, scoreVal = 0;
        String scoreType = null, scoreBound = "";
        long nodes = 0, nps = 0, timeMs = 0;
        String pv = "";
        String lastError = null;
        boolean hasExactScore = false;

        try {
            send("position fen " + fen);
            send("go movetime " + clampedMove);
            String line;
            while ((line = in.readLine()) != null) {
                String trimmed = line.trim();
                if (trimmed.isEmpty()) continue;

                if (trimmed.startsWith("info string ")) {
                    if (trimmed.contains("ERROR") || trimmed.contains("failed")) {
                        lastError = trimmed.substring("info string ".length());
                    }
                    continue;
                }

                if (trimmed.startsWith("info ")) {
                    InfoParsed p = parseInfo(trimmed);
                    boolean newDepth = p.depth > depth;
                    if (newDepth) {
                        depth = p.depth;
                        hasExactScore = false;
                    }
                    if (p.seldepth > 0) seldepth = p.seldepth;
                    if (p.nodes > 0) nodes = p.nodes;
                    if (p.nps > 0) nps = p.nps;
                    if (p.timeMs > 0) timeMs = p.timeMs;

                    boolean exactLine = p.scoreBound.isEmpty();
                    if (p.scoreType != null && (exactLine || !hasExactScore)) {
                        scoreType = p.scoreType;
                        scoreVal = p.scoreValue;
                        scoreBound = p.scoreBound;
                        if (exactLine) hasExactScore = true;
                    }
                    if (!p.pv.isEmpty() && (exactLine || pv.isEmpty())) {
                        pv = p.pv;
                    }
                    continue;
                }

                if (trimmed.startsWith("bestmove")) {
                    String[] parts = trimmed.split("\\s+");
                    String mv = parts.length > 1 ? parts[1] : null;
                    String ponder = (parts.length >= 4 && "ponder".equals(parts[2])) ? parts[3] : null;
                    boolean none = mv == null || "(none)".equals(mv);
                    return new Result(
                            none ? null : mv, ponder, depth, seldepth,
                            scoreType, scoreVal, scoreBound, nodes, nps, timeMs, pv,
                            none, false, lastError);
                }
            }
            if (timedOut[0]) return deadResult("Stockfish timed out");
            return deadResult(lastError != null ? lastError : "Stockfish stream closed (EOF)");
        } catch (IOException e) {
            if (timedOut[0]) return deadResult("Stockfish timed out");
            return deadResult(lastError != null ? lastError : ("IO error: " + e.getMessage()));
        } finally {
            watch.cancel();
        }
    }

    private TimerTask scheduleWatchdog(long delayMs, final boolean[] flag) {
        TimerTask task = new TimerTask() {
            @Override
            public void run() {
                if (flag != null) flag[0] = true;
                try { proc.destroyForcibly(); } catch (Exception ignored) {}
            }
        };
        try {
            watchdog.schedule(task, delayMs);
        } catch (IllegalStateException ignored) {}
        return task;
    }

    private Result deadResult(String error) {
        close();
        return new Result(null, null, 0, 0, null, 0, "", 0, 0, 0, "", false, true, error);
    }

    private static final class InfoParsed {
        int depth;
        int seldepth;
        String scoreType;
        int scoreValue;
        String scoreBound = "";
        long nodes;
        long nps;
        long timeMs;
        String pv = "";
    }

    private static InfoParsed parseInfo(String line) {
        InfoParsed p = new InfoParsed();
        String[] tok = line.split("\\s+");
        for (int i = 1; i < tok.length; i++) {
            String k = tok[i];
            if ("depth".equals(k) && i + 1 < tok.length) {
                p.depth = parseIntSafe(tok[++i]);
            } else if ("seldepth".equals(k) && i + 1 < tok.length) {
                p.seldepth = parseIntSafe(tok[++i]);
            } else if ("nodes".equals(k) && i + 1 < tok.length) {
                p.nodes = parseLongSafe(tok[++i]);
            } else if ("nps".equals(k) && i + 1 < tok.length) {
                p.nps = parseLongSafe(tok[++i]);
            } else if ("time".equals(k) && i + 1 < tok.length) {
                p.timeMs = parseLongSafe(tok[++i]);
            } else if ("score".equals(k) && i + 2 < tok.length) {
                String type = tok[++i];
                if ("cp".equals(type) || "mate".equals(type)) {
                    p.scoreType = type;
                    p.scoreValue = parseIntSafe(tok[++i]);
                    if (i + 1 < tok.length && ("lowerbound".equals(tok[i + 1]) || "upperbound".equals(tok[i + 1]))) {
                        p.scoreBound = tok[++i];
                    }
                }
            } else if ("pv".equals(k) && i + 1 < tok.length) {
                StringBuilder sb = new StringBuilder();
                int limit = Math.min(tok.length, i + 7);
                for (int j = i + 1; j < limit; j++) {
                    if (j > i + 1) sb.append(' ');
                    sb.append(tok[j]);
                }
                if (tok.length > limit) sb.append(" ...");
                p.pv = sb.toString();
                break;
            }
        }
        return p;
    }

    private static int parseIntSafe(String s) {
        try { return Integer.parseInt(s); } catch (NumberFormatException e) { return 0; }
    }

    private static long parseLongSafe(String s) {
        try { return Long.parseLong(s); } catch (NumberFormatException e) { return 0L; }
    }

    public void close() {
        closed = true;
        try { watchdog.cancel(); } catch (Exception ignored) {}
        try { proc.destroyForcibly(); } catch (Exception ignored) {}
        try { in.close(); } catch (Exception ignored) {}
        try { out.close(); } catch (Exception ignored) {}
    }
}
