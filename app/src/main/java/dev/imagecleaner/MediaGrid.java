package dev.imagecleaner;

import android.net.Uri;
import android.view.*;
import android.widget.*;
import androidx.recyclerview.widget.*;
import java.util.*;

@android.annotation.SuppressLint("ViewConstructor") // Created programmatically with a Screen host.
final class MediaGrid extends RecyclerView {
    record Tile(MediaItem item, String title, String subtitle, Runnable open) {}
    final Screen screen;
    private final GridLayoutManager layout;
    private final Preview preview;
    private final ScaleGestureDetector detector;
    private List<Tile> tiles = List.of();
    private final Map<Uri, MediaItem> marked = new LinkedHashMap<>();
    private final Runnable changed;
    private boolean pinching, albums, paused;
    private float scale;
    private int columns;

    MediaGrid(Screen screen, Runnable changed) {
        super(screen);
        this.screen = screen;
        this.changed = changed;
        columns = screen.getPreferences(0).getInt("columns", 3);
        layout = new GridLayoutManager(screen, columns);
        preview = new Preview(screen.library);
        setLayoutManager(layout);
        setItemAnimator(null);
        setAdapter(new Tiles());
        setPadding(screen.dp(5), 0, screen.dp(5), screen.dp(8));
        setClipToPadding(false);
        detector = new ScaleGestureDetector(screen, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScaleBegin(ScaleGestureDetector d) {
                scale = 1;
                return !albums;
            }
            @Override public boolean onScale(ScaleGestureDetector d) {
                scale *= d.getScaleFactor();
                if (scale > 1.19f || scale < 0.84f) {
                    int next = Math.max(1, Math.min(7, columns + (scale > 1 ? -1 : 1)));
                    scale = 1;
                    if (next == columns) return true;
                    View anchor = findChildViewUnder(d.getFocusX(), d.getFocusY());
                    int position = anchor == null ? layout.findFirstVisibleItemPosition()
                            : getChildAdapterPosition(anchor);
                    int top = anchor == null ? 0 : anchor.getTop();
                    columns = next;
                    layout.setSpanCount(columns);
                    if (position >= 0) layout.scrollToPositionWithOffset(position, top);
                    getAdapter().notifyItemRangeChanged(0, tiles.size());
                }
                return true;
            }
            @Override public void onScaleEnd(ScaleGestureDetector d) {
                screen.getPreferences(0).edit().putInt("columns", columns).apply();
            }
        });
        detector.setQuickScaleEnabled(false);
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) pinching = false;
        if (event.getPointerCount() > 1 && !pinching && !albums) {
            pinching = true;
            MotionEvent cancel = MotionEvent.obtain(event);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            super.dispatchTouchEvent(cancel);
            cancel.recycle();
            stopScroll();
        }
        detector.onTouchEvent(event);
        return pinching || super.dispatchTouchEvent(event);
    }

    List<MediaItem> selection() { return List.copyOf(marked.values()); }

    void clearSelection() {
        if (marked.isEmpty()) return;
        marked.clear();
        getAdapter().notifyItemRangeChanged(0, tiles.size(), "selection");
        changed.run();
    }

    private void toggle(Cell cell) {
        int position = cell.getBindingAdapterPosition();
        if (position == NO_POSITION || albums) return;
        MediaItem p = tiles.get(position).item;
        if (marked.remove(p.uri) == null) marked.put(p.uri, p);
        cell.mark(marked.containsKey(p.uri));
        changed.run();
    }

    void display(List<Tile> data, boolean albums, boolean reset) {
        // Never carry a selection into a different group, filter, or changed library.
        if (reset || albums) marked.clear();
        this.albums = albums;
        int oldSize = tiles.size();
        tiles = data;
        layout.setSpanCount(albums ? 2 : columns);
        if (oldSize != data.size()) {
            getAdapter().notifyItemRangeRemoved(0, oldSize);
            getAdapter().notifyItemRangeInserted(0, data.size());
        } else getAdapter().notifyItemRangeChanged(0, tiles.size());
        if (reset) scrollToPosition(0);
    }

    void resume() {
        paused = false;
        getAdapter().notifyItemRangeChanged(0, tiles.size());
    }

    void purge() {
        paused = true;
        preview.purge();
        for (int i = 0; i < getChildCount(); i++) {
            if (getChildViewHolder(getChildAt(i)) instanceof Cell cell) preview.clear(cell.image);
        }
        getAdapter().notifyItemRangeChanged(0, tiles.size());
    }

    void close() { preview.close(); }

    private class Cell extends ViewHolder {
        final ImageView image = new ImageView(screen);
        final TextView title = screen.single("", 15, Screen.TEXT);
        final TextView subtitle = screen.single("", 12, Screen.TEXT);
        final ImageView play = screen.symbol(R.drawable.play, Screen.TEXT);
        final LinearLayout labels = screen.column();
        final ImageView tick = screen.symbol(R.drawable.check, Screen.INK);
        final View border = new View(screen);

        void mark(boolean on) {
            itemView.setSelected(on);
            tick.setVisibility(on ? VISIBLE : GONE);
            border.setVisibility(on ? VISIBLE : GONE);
        }

        Cell(FrameLayout frame) {
            super(frame);
            frame.setLayoutParams(new LayoutParams(Screen.MATCH, Screen.WRAP));
            screen.pad(frame, 2, 2);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setBackground(screen.shape(Screen.PANEL, 8));
            image.setClipToOutline(true);
            frame.addView(image, Screen.MATCH, Screen.MATCH);
            labels.addView(title);
            labels.addView(subtitle);
            screen.pad(labels, 9, 7);
            labels.setBackground(screen.shape(0xbd101517, 8));
            frame.addView(labels, new FrameLayout.LayoutParams(Screen.MATCH, Screen.WRAP, Gravity.BOTTOM));
            play.setBackground(screen.shape(0x90000000, 20));
            screen.pad(play, 3, 3);
            frame.addView(play, new FrameLayout.LayoutParams(screen.dp(24), screen.dp(24),
                    Gravity.END | Gravity.TOP));
            var outline = screen.shape(0x22101517, 8);
            outline.setStroke(screen.dp(3), Screen.MINT);
            border.setBackground(outline);
            frame.addView(border, Screen.MATCH, Screen.MATCH);
            tick.setBackground(screen.shape(Screen.MINT, 14));
            screen.pad(tick, 4, 4);
            var badge = new FrameLayout.LayoutParams(screen.dp(26), screen.dp(26), Gravity.START | Gravity.TOP);
            badge.setMargins(screen.dp(4), screen.dp(4), screen.dp(4), 0);
            frame.addView(tick, badge);
        }
    }

    private class Tiles extends Adapter<Cell> {
        @Override public Cell onCreateViewHolder(ViewGroup parent, int type) {
            return new Cell(new FrameLayout(screen) {
                @Override protected void onMeasure(int width, int height) {
                    super.onMeasure(width, MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(width),
                            MeasureSpec.EXACTLY));
                }
            });
        }
        @Override public void onBindViewHolder(Cell cell, int i) {
            Tile tile = tiles.get(i);
            cell.title.setText(tile.title);
            cell.title.setVisibility(albums || columns == 1 ? VISIBLE : GONE);
            cell.subtitle.setText(tile.subtitle);
            cell.labels.setVisibility(albums || columns <= 2 ? VISIBLE : GONE);
            cell.play.setVisibility(tile.item.video() ? VISIBLE : GONE);
            cell.itemView.setContentDescription(tile.title + ", " + tile.subtitle);
            cell.mark(!albums && marked.containsKey(tile.item.uri));
            screen.click(cell.itemView, albums ? tile.open : () -> toggle(cell));
            cell.itemView.setOnLongClickListener(albums ? null : v -> {
                tile.open.run();
                return true;
            });
            cell.itemView.setLongClickable(!albums);
            if (paused) preview.clear(cell.image);
            else preview.show(cell.image, tile.item, albums || columns <= 2 ? 640 : 320);
        }
        @Override public void onBindViewHolder(Cell cell, int i, List<Object> payloads) {
            if (payloads.isEmpty()) onBindViewHolder(cell, i);
            else cell.mark(!albums && marked.containsKey(tiles.get(i).item.uri));
        }
        @Override public int getItemCount() { return tiles.size(); }
        @Override public void onViewRecycled(Cell cell) { preview.clear(cell.image); }
    }
}
