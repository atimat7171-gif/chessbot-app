#!/data/data/ai.antigem/files/usr/bin/sh
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
src=src/com/antigem/chessbot
javac -nowarn -source 8 -target 8 -d "$out" "$src/ChessLogic.java" "$src/BotLog.java" \
    "$src/Stockfish.java" "$src/HumanPlay.java" test/TestChessBot.java test/TestHumanPlay.java
engine=./lib/arm64-v8a/libstockfish.so
java -cp "$out" TestChessBot "$engine"
java -cp "$out" com.antigem.chessbot.TestHumanPlay "$engine"
