# ♟️ ChessBot (Android Accessibility Companion)

An open-source, standalone Android Accessibility companion app that reads a Chess.com board via Android Accessibility nodes, evaluates positions locally with **Stockfish 19**, and plays or proposes moves with safe confirmation, recovery, and a live in-app diagnostic console.

[![Platform](https://img.shields.io/badge/Android-8.0%2B%20(API%2026%2B)-3DDC84?style=for-the-badge&logo=android&logoColor=white)](https://developer.android.com)
[![Built by AI](https://img.shields.io/badge/Built%20by%20AI-100%25-6366F1?style=for-the-badge)](https://github.com/atimat7171-gif/chessbot-app)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue?style=for-the-badge)](./LICENSE)
[![Release](https://img.shields.io/github/v/release/atimat7171-gif/chessbot-app?style=for-the-badge&color=success)](https://github.com/atimat7171-gif/chessbot-app/releases)

---

## 🤖 Credits & AI-Built Notice

> **Built 100% by AI.**
> This application—including its Java source code, state machine, chess validation helpers, UI, test suite, and documentation—was designed, written, tested, and packaged by AI directly on an Android device using Termux (`aapt2`, `javac`, `d8`, and `apksigner`).
>
> **Chess Engine Credit:** Analysis and move generation are powered by **Stockfish 19** by the Stockfish developers ([stockfishchess.org](https://stockfishchess.org), [official-stockfish/Stockfish](https://github.com/official-stockfish/Stockfish)), licensed under GPLv3 (see [THIRD_PARTY_NOTICES.md](./THIRD_PARTY_NOTICES.md)).

---

## ✨ Features

- **No Screen Capture & No Game Modification**: Reads Chess.com's accessibility tree directly (square descriptions such as `"White Pawn on e2"` and `"e4, empty"`), requiring no MediaProjection screen-recording permission and no root access.
- **In-App Diagnostic Console (`MainActivity` & `BotLog`)**:
  - Real-time, color-coded structured event log (`INFO`, `BOARD`, `ENGINE`, `MOVE`, `WARN`, `ERROR`) stored in an in-memory ring buffer (350 entries) and saved to `chessbot.log`.
  - Filter buttons (`All`, `Moves`, `Errors`), `Auto` / `Manual` scroll toggle, `Copy` to clipboard, and `Clear`.
  - **Board / FEN / Engine Inspector**: Displays an ASCII 8×8 board with coordinates, selectable/copyable FEN (`Copy FEN`), and live Stockfish UCI telemetry (`Last`, `Pend`, `Eval`, `Depth/SelDepth`, `Nodes`, `Time`, `PV`).
  - **`Test UCI` Self-Test**: Runs Stockfish locally on the starting position inside the app so you can verify engine output and console rendering before opening Chess.com.
- **Reliable Chess State & Engine Integration (`ChessLogic` & `Stockfish`)**:
  - Full board sanity checks (single kings, non-adjacent kings, no back-rank pawns, piece limits).
  - Pre-search opponent-check guard (`inCheck`) so illegal check FENs are never sent to Stockfish.
  - Castling (`KQkq`) and observed en passant (`ep`) tracking in FEN, plus automatic revocation and recalculation if Chess.com rejects an inferred castling move.
  - Checkmate / stalemate (`bestmove (none)`) handling without spin-looping.
  - Out-of-process Stockfish watchdog timeout and automatic engine restart on crash (up to 3 consecutive retries).
- **Safe Move Confirmation & Recovery (`BotService` & `TapService`)**:
  - **2-frame settle debouncing** avoids reading mid-animation board transitions.
  - **Pre-tap re-verification** aborts tapping if the board changed or vanished while Stockfish was thinking.
  - **Fast-reply detection** distinguishes an exact move confirmation (`CONFIRMED_EXACT`) from an instant opponent counter-move (`CONFIRMED_WITH_REPLY`) so the bot does not stall.
  - **Smart tap recovery**: Tries destination-only completion first if the source square remained selected, then retries source+destination and promotion picker buttons (`queen`, `rook`, `bishop`, `knight`).
  - **Optional Safe Step Mode**: Check `Confirm move before tapping` to inspect each proposed move and approve (`PLAY` / `Confirm & Tap`) or `SKIP` manually.
  - **Draggable Floating Overlay**: Compact status bar with `PAUSE`/`RESUME`, `SYNC`, `LOG`, and `STOP`.

---

## 📥 Download & Installation

1. Download the signed APK (`ChessBot-v2.0.0.apk`) from [GitHub Releases](https://github.com/atimat7171-gif/chessbot-app/releases).
2. Install the APK on an **Android 8.0+ (`arm64-v8a`)** device.
   - *Android 13+ note*: If Accessibility permission is greyed out as restricted, open **Settings → Apps → ChessBot → `⋮` (top right) → Allow restricted settings** first.
3. Open **ChessBot** and complete setup:
   - Tap **`1. Access: OFF`** → turn **ON** the **ChessBot** accessibility service.
   - Tap **`2. Overlay: OFF`** → enable **Display over other apps** so the draggable floating controller appears over Chess.com.

---

## 🎮 How to Use

1. **Quick Verification (Optional)**:
   - Inside **ChessBot**, tap **`Test UCI`**. You should see the starting board, FEN, Stockfish evaluation, and `Self-test OK` in the Console Log.
2. **Choose Safety & Speed Options**:
   - Tap **`Time: 700ms`** to cycle think time between `300ms`, `700ms`, `1500ms`, and `3000ms`.
   - *(Recommended for first run)* Check **`Confirm move before tapping (safe step mode)`** so you can approve every move manually before any tap occurs. Uncheck it for hands-free play.
3. **Start a Game on Chess.com**:
   - Open **Chess.com** and start a game (try an offline/bot match first).
   - Switch back to **ChessBot** and tap **`Play White`** or **`Play Black`** matching your color (start either at the opening position or when it is your side's turn).
   - Switch back to **Chess.com**.
4. **Floating Panel Controls**:
   - Drag the top text of the floating overlay to move it off the board.
   - **`PAUSE` / `RESUME`**: Pause tapping while keeping the board/FEN/log monitor active.
   - **`SYNC`**: Force an immediate board re-read and clear any stuck pending-move state.
   - **`LOG`**: Jump directly back to `MainActivity` to inspect the board, FEN, Stockfish output, or copy logs.
   - **`PLAY <move>` / `SKIP`**: Appears when safe confirmation mode is enabled.
   - **`STOP`**: Shut down `BotService` and Stockfish cleanly.

---

## 🧱 Architecture Overview

```text
src/com/antigem/chessbot/
├── MainActivity.java   # In-app console, Board/FEN/Engine cards, controls, Test UCI
├── BotService.java     # Main state machine, settle debounce, recovery, floating overlay
├── TapService.java     # AccessibilityService tree reader, multi-window fallback, gesture taps
├── ChessLogic.java     # Pure-Java sanity checks, check detection, FEN, move/transition logic
├── Stockfish.java      # UCI subprocess client, info parser, timeout watchdog, health checks
├── BotLog.java         # Thread-safe structured event ring buffer & live state store
└── Vision.java         # Legacy template/vision utilities retained for compatibility
test/
├── TestChessBot.java   # Unit tests (ChessLogic, BotLog) + live Stockfish UCI integration tests
├── TestVision.java     # Legacy vision test harness
└── TestTpl.java        # Legacy template test harness
```

---

## 🛠️ Build from Source & Run Tests

Built without Gradle using standard Android CLI tools (`aapt2`, `javac` Java 8, `d8`, `apksigner`, `keytool`, `python3`).

### Prerequisites
1. Place an Android SDK `android.jar` (API 34 recommended) at `sdk/android.jar`.
2. Place an `arm64-v8a` Stockfish binary at `lib/arm64-v8a/libstockfish.so`.
   - You can obtain Stockfish 19 from [official-stockfish/Stockfish](https://github.com/official-stockfish/Stockfish) or extract `lib/arm64-v8a/libstockfish.so` from the release APK.

### Build Signed APK
```bash
chmod +x build.sh
./build.sh
apksigner verify --verbose --print-certs ChessBot.apk
```
(`build.sh` generates a local `key.jks` automatically if missing and outputs `ChessBot.apk`.)

### Run Unit & Stockfish Integration Tests
```bash
mkdir -p "$TMPDIR/chessbot-test"
javac -nowarn -source 8 -target 8 -d "$TMPDIR/chessbot-test" \
  src/com/antigem/chessbot/ChessLogic.java \
  src/com/antigem/chessbot/BotLog.java \
  src/com/antigem/chessbot/Stockfish.java \
  test/TestChessBot.java
java -cp "$TMPDIR/chessbot-test" TestChessBot ./lib/arm64-v8a/libstockfish.so
```

---

## ⚠️ Known Limitations & Disclaimer

- **Accessibility Label Dependency**: `TapService` expects English Chess.com node labels (`"White Pawn on e2"`, `"e4, empty"`, and promotion controls containing `"queen"`, `"rook"`, `"bishop"`, `"knight"`).
- **Mid-Game Attachment**: When started mid-game, castling availability is inferred from pieces on home squares and automatically revoked if rejected by the board; en passant squares are tracked only for double pawn pushes observed during the session; halfmove clock defaults to `0`.
- **Architecture & Service Limits**: Prebuilt release targets `arm64-v8a` only; `BotService` runs without a foreground notification service, so aggressive OEM battery savers may restrict extended idle sessions.
- **Educational & Experimental Use**: Provided as-is under the [MIT License](./LICENSE) for learning Android Accessibility Services, UCI engine integration, and automated state-machine design. Use responsibly and only in offline/practice environments permitted by platform rules. Not affiliated with Chess.com or Stockfish.
