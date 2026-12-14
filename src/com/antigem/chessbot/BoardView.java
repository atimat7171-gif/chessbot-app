package com.antigem.chessbot;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/** Read-only board from the same snapshot as the FEN inspector. */
final class BoardView extends View {
    private static final String PIECES = "KQRBNP";
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final char[] squares = new char[64];
    private boolean white;
    private String move = "";

    BoardView(Context context) {
        super(context);
    }

    void setPosition(String fen, boolean white, String lastMove, String ascii) {
        this.white = white;
        move = ChessLogic.validUciMove(lastMove) ? lastMove : "";
        java.util.Arrays.fill(squares, '.');
        int index = 0;
        for (int i = 0; i < fen.length() && index < 64; i++) {
            char ch = fen.charAt(i);
            if (ch == ' ') break;
            if (ch >= '1' && ch <= '8') index += ch - '0';
            else if (ch != '/') squares[index++] = ch;
        }
        setContentDescription(ascii);
        invalidate();
    }

    @Override protected void onMeasure(int w, int h) {
        int size = Math.min(MeasureSpec.getSize(w), Math.round(420 * getResources().getDisplayMetrics().density));
        setMeasuredDimension(MeasureSpec.getSize(w), size);
    }

    @Override protected void onDraw(Canvas canvas) {
        float cell = getHeight() / 8f;
        canvas.translate((getWidth() - getHeight()) / 2f, 0);
        for (int pos = 0; pos < 64; pos++) {
            int index = white ? pos : 63 - pos;
            int row = pos / 8, col = pos % 8;
            float x = col * cell, y = row * cell;
            boolean light = (row + col) % 2 == 0;
            String file = String.valueOf((char) ('a' + index % 8));
            String rank = String.valueOf(8 - index / 8);
            String square = file + rank;
            boolean marked = move.startsWith(square) || move.startsWith(square, 2);
            paint.setColor(marked ? 0xFFE7C47E : light ? 0xFFDCE8DD : 0xFF5C9386);
            canvas.drawRect(x, y, x + cell, y + cell, paint);

            paint.setColor(light || marked ? 0xFF365951 : 0xFFFFFFFF);
            paint.setTextSize(cell * 0.20f);
            paint.setTextAlign(Paint.Align.LEFT);
            if (col == 0) canvas.drawText(rank, x + 1, y + cell * 0.21f, paint);
            if (row == 7) canvas.drawText(file, x + cell * 0.84f, y + cell * 0.97f, paint);

            char piece = squares[index];
            int kind = PIECES.indexOf(Character.toUpperCase(piece));
            if (kind < 0) continue;
            boolean pale = Character.isUpperCase(piece);
            String glyph = String.valueOf((char) (0x265A + kind));
            paint.setTextSize(cell * 0.79f);
            paint.setTextAlign(Paint.Align.CENTER);
            if (!paint.hasGlyph(glyph)) glyph = String.valueOf(Character.toUpperCase(piece));
            float baseline = y + (cell - paint.ascent() - paint.descent()) / 2;
            float center = x + cell / 2;
            if (pale) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(cell * 0.043f);
                paint.setColor(0xFF152526);
                canvas.drawText(glyph, center, baseline, paint);
                paint.setStyle(Paint.Style.FILL);
            }
            paint.setColor(pale ? 0xFFFFFEF4 : 0xFF122125);
            canvas.drawText(glyph, center, baseline, paint);
        }
    }
}
