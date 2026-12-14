<p align="center">
  <img src="docs/images/knight.svg" width="88" alt="ChessBot knight icon">
</p>
<h1 align="center">ChessBot</h1>
<p align="center">
  A native Android chess companion for practice against computer opponents.<br>
  Compare moves, inspect positions and run Stockfish 19 on your phone.
</p>
<p align="center">
  <a href="https://github.com/atimat7171-gif/chessbot-app/releases/download/v3.0.0/ChessBot-v3.0.0.apk"><strong>Download APK · v3.0.0</strong></a> &nbsp; · &nbsp;
  <a href="#first-run">First run</a> &nbsp; · &nbsp;
  <a href="docs/DEVELOPMENT.md">Build from source</a> &nbsp; · &nbsp;
  <a href="https://github.com/atimat7171-gif/chessbot-app/releases/tag/v3.0.0">Release notes</a>
</p>
<p align="center">
  <img alt="Android 8.0 and later" src="https://img.shields.io/badge/Android-8.0%2B-8EE7C9?style=flat-square">
  <img alt="ARM64" src="https://img.shields.io/badge/ABI-arm64--v8a-263A40?style=flat-square">
  <img alt="Stockfish 19" src="https://img.shields.io/badge/Stockfish-19-8EE7C9?style=flat-square">
  <a href="LICENSE"><img alt="App license MIT" src="https://img.shields.io/badge/App_license-MIT-263A40?style=flat-square"></a>
</p>

<p align="center">
  <a href="docs/images/play.png"><img src="docs/images/play.png" width="31%" alt="Play tab with Human Play, think time, move confirmation and side controls"></a>
  &nbsp;
  <a href="docs/images/board.png"><img src="docs/images/board.png" width="31%" alt="Board tab showing the opening position, highlighted e2 and e4, and engine evaluation"></a>
  &nbsp;
  <a href="docs/images/log.png"><img src="docs/images/log.png" width="31%" alt="Log tab showing two local engine tests and the event filters"></a>
</p>
<p align="center"><sub>Play · Board · Log &nbsp; — &nbsp; UI illustrations based on the v3.0.0 layouts, with example positions and log values. Select an image to enlarge it.</sub></p>

## First run

**Try the engine before granting permissions.** Install the [signed APK](https://github.com/atimat7171-gif/chessbot-app/releases/download/v3.0.0/ChessBot-v3.0.0.apk) on an ARM64 device running Android 8.0 or later. You can check the download against [SHA256SUMS](https://github.com/atimat7171-gif/chessbot-app/releases/download/v3.0.0/SHA256SUMS).

1. Open **Play**. Start with **Human Play** and **0.7 s**.
2. Open **Board** and tap **Test UCI**. ChessBot asks the local engine to analyze the starting position. A highlighted pair such as e2 and e4 shows the suggested move. The pieces stay in their starting positions.
3. Open **Log** and look for **Self-test OK**. Switch to **Engine** in Play and run the test again to compare the two searches.

The local test runs without a Chess.com session, Accessibility, an overlay or a network connection. The two styles can choose the same move.

## Choose a playing style

| | Human Play · default | Engine |
| --- | --- | --- |
| Search | Up to four candidate moves | One principal variation |
| Choice | Favors strong moves, with some opening variety and occasional inaccuracies | Always uses Stockfish's top choice |
| Try it for | Exploring alternatives in a familiar position | Checking a tactical line |

**Think time** gives Stockfish 0.3, 0.7, 1.5 or 3 seconds per search. Longer searches can reach greater depth. ChessBot remembers your style, time and confirmation preference. Style changes take effect on the next search.

[See how move selection works](docs/DEVELOPMENT.md#how-human-play-makes-a-choice) for the scoring limits, a worked example and the source.

## Practice against a computer

ChessBot reads the visible Chess.com board through Android Accessibility. It can propose a move for approval or tap it automatically. Use this with computer opponents in permitted practice sessions. The app does not check the opponent type. See the [Chess.com Fair Play Policy](https://www.chess.com/legal/fair-play).

1. In **Play**, tap **Enable access** and enable the ChessBot service in Android settings. This lets it inspect accessible windows and perform taps. The board reader expects English square descriptions.
2. Tap **Enable overlay** if you want the floating panel. Turn on **Confirm before each move** for your first session.
3. Open a new computer game in Chess.com. Switch to ChessBot, choose **Play White** or **Play Black** for your side, then return to the board. From the starting position, Black waits for White's first move.
4. Review each suggestion. Tap **PLAY** on the panel or **Confirm & Tap** in ChessBot. **SKIP** cancels the proposal and waits for a board change. With confirmation off, ChessBot taps automatically.
5. Tap **STOP** when finished. Disable Accessibility in Android settings when you no longer need the service.

### Floating controls

<p align="center">
  <img src="docs/images/overlay.png" width="716" alt="Illustrated floating panel while waiting for the opponent and while approving a move">
</p>

Drag the panel by its title to keep the squares visible. **PAUSE** suspends move execution. **RESUME** continues the session. **LOG** opens the event list. **SYNC** clears the pending move, reads the board again and unpauses the session. Use it when the board is stable and it is your turn.

## Read the position

| Board field | Meaning |
| --- | --- |
| **Last / Pend** | The last recorded move and the move awaiting verification. In a local test, Last shows the proposed opening. |
| **Eval** | Score for the side being analyzed. +0.30 is about 30 centipawns in its favor. M3 signals a forced mate in three. |
| **Depth / Nodes / Time** | Search depth and selective depth, positions examined and elapsed engine time. |
| **PV** | Principal variation, the continuation the engine expects. |
| **Copy FEN** | Copies the position in Forsyth–Edwards Notation. Long-press the board to copy the text diagram instead. |

## Troubleshooting

| Symptom | What to check |
| --- | --- |
| Test UCI is unavailable | Stop the active session and wait for any previous test to finish. |
| No board or partial board | Check **Enable access**, show the entire board, close dialogs and verify the Chess.com interface is in English. The reader needs 64 squares. |
| No floating panel | Check **Display over other apps** for ChessBot. The app controls still work without the panel. |
| Wrong side or uncertain castling rights | Start a new session from the initial position. An existing board cannot reveal every earlier king, rook or pawn move. |
| A session stops unexpectedly | Check **Log → Errors**. Some devices restrict background services. |

**Local data** · ChessBot needs no screen recording or root access. The APK requests no Internet permission. Log keeps the latest 350 entries in memory. During sessions the app can also append events to `chessbot.log` in its app-specific files directory. **Clear** empties the in-memory list. Review copied logs for positions and window package names before sharing.

## Explore the code

The Java app was built with AI on Android using Termux tools. The [developer guide](docs/DEVELOPMENT.md) walks through the engine setup, an executable [Java example](examples/Opening.java), tests and APK signing. After preparing the engine and Android SDK, run these commands from the project root.

```bash
sh test/run.sh
bash build.sh
apksigner verify --verbose --print-certs ChessBot.apk
```

- [MainActivity](src/com/antigem/chessbot/MainActivity.java) and [BoardView](src/com/antigem/chessbot/BoardView.java) draw the tabs and board.
- [HumanPlay](src/com/antigem/chessbot/HumanPlay.java) chooses among variations returned by the [Stockfish client](src/com/antigem/chessbot/Stockfish.java).
- [BotService](src/com/antigem/chessbot/BotService.java) coordinates the board reader, move confirmation and recovery.

## Credits and licenses

ChessBot's Android code uses the [MIT license](LICENSE). The bundled engine is [Stockfish 19](https://github.com/official-stockfish/Stockfish/releases/tag/sf_19), by the Stockfish developers, distributed under the [GNU GPL v3](docs/licenses/Stockfish-GPL-3.0.txt). See [third-party notices and engine source](THIRD_PARTY_NOTICES.md). ChessBot is independent of Chess.com and the Stockfish project.
