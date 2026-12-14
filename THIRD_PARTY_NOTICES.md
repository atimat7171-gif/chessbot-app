# Third-party notices

ChessBot's Android code is covered by the [MIT license](LICENSE). The APK also includes a separate program with its own license.

## Stockfish 19

[Stockfish](https://stockfishchess.org/) is developed by the [Stockfish contributors](https://github.com/official-stockfish/Stockfish/blob/sf_19/AUTHORS). It is distributed under the [GNU General Public License, version 3](docs/licenses/Stockfish-GPL-3.0.txt).

ChessBot v3.0.0 runs the unmodified Android ARM64 executable as a separate process over standard UCI input and output. The file is renamed from `stockfish-android-arm64-universal` to `lib/arm64-v8a/libstockfish.so` for APK packaging.

- [Upstream release and build information](https://github.com/official-stockfish/Stockfish/releases/tag/sf_19)
- [Original archive with engine, source, scripts and license](https://github.com/official-stockfish/Stockfish/releases/download/sf_19/stockfish-android-arm64-universal.tar.gz)
- [Corresponding engine source bundled with the ChessBot release](https://github.com/atimat7171-gif/chessbot-app/releases/download/v3.0.0/Stockfish-19-source.tar.gz)
- [Source tree at sf_19](https://github.com/official-stockfish/Stockfish/tree/sf_19)

| File | SHA-256 |
| --- | --- |
| Upstream archive | `ebb24051aa4a222b4daaf049b882ecf1163d370c128fe02316602643f4d5e426` |
| Engine executable | `ffd8fc2004d3d19f9fdab95d84c92709aea92e8d3af405eda0b281b23cf1daf8` |

ChessBot is an independent project. Chess.com and Stockfish are not affiliated with ChessBot.
