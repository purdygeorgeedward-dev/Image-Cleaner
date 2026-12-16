package dev.imagecleaner;

import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;

/** Pinned outside the scrolling content, including on short screens. */
final class FileActions {
    final LinearLayout bar;
    private final Button delete;
    private final Screen host;

    FileActions(Screen host, boolean vault, Runnable remove, Runnable move) {
        this.host = host;
        bar = host.row();
        host.pad(bar, 12, 8);
        bar.setBackgroundColor(Screen.BG);
        delete = action("DELETE", R.drawable.trash, Color.WHITE, 0xffce263c, remove);
        host.fill(bar, delete);
        host.gap(bar, 10);
        host.fill(bar, action(vault ? "UNHIDE" : "HIDE", vault ? R.drawable.unlock : R.drawable.vault,
                Screen.INK, Screen.MINT, move));
        host.root.addView(bar, Screen.MATCH, Screen.WRAP);
    }

    private Button action(String label, int icon, int text, int background, Runnable onClick) {
        Button b = new Button(host);
        b.setAllCaps(false);
        b.setText(label);
        b.setTextColor(text);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(host.shape(background, 16));
        b.setStateListAnimator(null);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(host.dp(host.getResources().getConfiguration().screenHeightDp < 480 ? 52 : 66));
        b.setGravity(Gravity.CENTER);
        b.setMaxLines(1);
        b.setAutoSizeTextTypeUniformWithConfiguration(12, 21, 1, TypedValue.COMPLEX_UNIT_SP);
        host.pad(b, 12, 5);
        Drawable image = host.icon(icon, text);
        b.setCompoundDrawablesRelativeWithIntrinsicBounds(image, null, null, null);
        b.setCompoundDrawablePadding(host.dp(5));
        host.click(b, onClick);
        return b;
    }

    void count(int count) {
        delete.setText(count == 0 ? "DELETE" : host.getString(R.string.delete_count, count));
    }
}
