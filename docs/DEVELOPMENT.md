[ChessBot](../README.md) / Developer guide

# Run an opening search, then build the APK

The engine client and chess logic run on a JVM. You can try them without installing ChessBot or granting Android permissions. The commands below use a Bash shell on ARM64 Android, a JDK with `javac`, and a working directory inside the terminal app's private storage. Shared storage often disallows executable files.

## 1. Get the source and engine

```bash
git clone https://github.com/atimat7171-gif/chessbot-app.git
cd chessbot-app
git checkout v3.0.0
mkdir -p lib/arm64-v8a build/example
curl -fL https://github.com/official-stockfish/Stockfish/releases/download/sf_19/stockfish-android-arm64-universal.tar.gz -o build/sf19.tar.gz
echo "ebb24051aa4a222b4daaf049b882ecf1163d370c128fe02316602643f4d5e426  build/sf19.tar.gz" | sha256sum -c -
```

Continue after the checksum reports **OK**. Extract the executable, keeping the exact name expected by the APK packager.

```bash
tar -xOzf build/sf19.tar.gz stockfish/stockfish-android-arm64-universal > lib/arm64-v8a/libstockfish.so
chmod +x lib/arm64-v8a/libstockfish.so
echo "ffd8fc2004d3d19f9fdab95d84c92709aea92e8d3af405eda0b281b23cf1daf8  lib/arm64-v8a/libstockfish.so" | sha256sum -c -
```

## 2. Compare both playing styles

[Opening.java](../examples/Opening.java) starts Stockfish, asks it to evaluate White's first move and closes the process. It uses the same `HumanPlay.search` method as **Board → Test UCI**.

```bash
src=src/com/antigem/chessbot
javac -d build/example "$src/ChessLogic.java" "$src/Stockfish.java" "$src/HumanPlay.java" examples/Opening.java
for style in human engine; do
  java -cp build/example com.antigem.chessbot.Opening ./lib/arm64-v8a/libstockfish.so "$style"
done
```

One run produced this output. Your move, score and search depth may differ.

```text
Human  ·  Best line
e2e4  <=+0.24  depth 13
PV  e2e4 c7c5
Engine  ·  Best line
e2e4  <=+0.29  depth 15
PV  e2e4 e7e5
```

Here `e2e4` means move the pawn from e2 to e4. The first line of play continues with Black's `c7c5`. The `<=` marker means the engine reported an upper bound. The selector keeps the top move when its score is a bound.

## 3. Follow a move through the code

| Step | Source | What to look for |
| --- | --- | --- |
| Read | [TapService](../src/com/antigem/chessbot/TapService.java) | `inspectBoard` collects all 64 English square descriptions from accessible windows. |
| Validate | [ChessLogic](../src/com/antigem/chessbot/ChessLogic.java) | `sanity`, `inCheck` and `buildFen` turn a board snapshot into a position string. |
| Search | [Stockfish](../src/com/antigem/chessbot/Stockfish.java) | `searchLines` sends UCI commands to the native process. A new first line clears the previous batch. |
| Choose | [HumanPlay](../src/com/antigem/chessbot/HumanPlay.java) | `choose` filters by evaluation and `preference` weights chess principles. |
| Confirm | [BotService](../src/com/antigem/chessbot/BotService.java) | Rechecks the board before tapping and tracks the expected position, including immediate replies. |
| Display | [MainActivity](../src/com/antigem/chessbot/MainActivity.java) · [BoardView](../src/com/antigem/chessbot/BoardView.java) | The three tabs, settings, self-test and 8×8 canvas. |
| Diagnose | [BotLog](../src/com/antigem/chessbot/BotLog.java) | State snapshots and the latest 350 events. |

### How Human Play makes a choice

Stockfish searches up to four variations in the time budget. In check, the app uses one line. The selector keeps the engine move for mate scores, top moves that check or promote, searches below depth 7 and positions with no suitable alternatives.

For ordinary choices, an alternative must have an exact score at the same depth in the same batch. The usual window is 0–22 centipawns behind the top move. A draw with 8% probability tries the 23–65 centipawn window. If no move qualifies there, the best move wins. The selector rejects alternatives below −65 centipawns for the moving side. It favors developing a knight or bishop, castling and central pawn moves.

For example, with scores of +0.30, +0.23, −0.10 and −1.00, the first two are close, the third is a possible inaccuracy and the fourth is excluded. A deeper search may evaluate the position differently. The 8% draw does not predict the fraction of mistakes in a game.

## 4. Test and package

```bash
sh test/run.sh
```

[TestChessBot](../test/TestChessBot.java) covers chess state, log behavior, engine integration and recovery. [TestHumanPlay](../test/TestHumanPlay.java) checks the selection rules, samples 10,000 synthetic choices and switches a real engine between search modes. The number of live variations can change between runs.

For the APK, put Android SDK platform 34's `android.jar` at `sdk/android.jar`. Make `aapt2`, `javac`, `d8`, `python3`, `keytool` and `apksigner` available in PATH. [build.sh](../build.sh) regenerates `build/` and `gen/`, so move anything you want to keep out of those directories first.

```bash
bash build.sh
apksigner verify --verbose --print-certs ChessBot.apk
```

The script creates a **local test key** at `key.jks` if one is missing. Its test password is public. Keep your signing key private and use separate credentials for your own releases. Android requires a matching signer for in-place updates. A local build with a new key cannot update the published APK in place.

**Device smoke test** — Open Board, tap Test UCI, verify that the position appears and check Log for `Self-test OK`. Switch style and repeat. The local test does not exercise Accessibility or overlay gestures.
