package dev.imagecleaner;

import android.app.*;
import android.graphics.*;
import android.media.*;
import android.view.*;
import android.widget.*;
import java.io.*;

/** Secure, transient preview. Encrypted video is served directly to the decoder. */
final class Viewer {
    private final Screen screen;
    private final Dialog dialog;
    private final FrameLayout frame;
    private MediaPlayer player;
    private SealedFile vault;
    private final TextureView texture;
    private Surface surface;
    private boolean ready;
    private final SeekBar seek;

    Viewer(Screen screen) {
        this.screen = screen;
        dialog = new Dialog(screen, android.R.style.Theme_Material_NoActionBar_Fullscreen);
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        frame = new FrameLayout(screen);
        frame.setBackgroundColor(Color.BLACK);
        texture = new TextureView(screen);
        seek = new SeekBar(screen);
        dialog.setContentView(frame);
        dialog.setOnDismissListener(d -> release());
    }

    void image(Bitmap bitmap) {
        ImageView image = new ImageView(screen);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setImageBitmap(bitmap);
        image.setOnClickListener(v -> close());
        frame.addView(image);
        show();
    }

    void video(MediaItem item, SealedFile encrypted) {
        vault = encrypted;
        player = new MediaPlayer();
        try {
            if (vault == null) player.setDataSource(screen, item.uri);
            else player.setDataSource(new MediaDataSource() {
                @Override public long getSize() { return encrypted.size; }
                @Override public int readAt(long position, byte[] bytes, int offset, int size)
                        throws IOException { return encrypted.read(position, bytes, offset, size); }
                @Override public void close() throws IOException { encrypted.close(); }
            });
            player.setOnErrorListener((p, what, extra) -> {
                screen.toast("Video cannot be played.");
                close();
                return true;
            });
            player.setOnPreparedListener(p -> {
                if (player == null) return;
                ready = true;
                seek.setMax(p.getDuration());
                fit();
                p.start();
                tick();
            });
            texture.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
                @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
                    if (player == null) return;
                    surface = new Surface(st);
                    player.setSurface(surface);
                    player.prepareAsync();
                }
                @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) { fit(); }
                @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) { return true; }
                @Override public void onSurfaceTextureUpdated(SurfaceTexture st) {}
            });
            frame.addView(texture);
            LinearLayout controls = screen.row();
            controls.setBackgroundColor(0x99222222);
            screen.pad(controls, 12, 12);
            TextView toggle = screen.button("Play / pause", 0, false, () -> {
                if (!ready) return;
                if (player.isPlaying()) player.pause(); else player.start();
            });
            controls.addView(toggle);
            seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar bar, int value, boolean user) {
                    if (user && ready) player.seekTo(value);
                }
                @Override public void onStartTrackingTouch(SeekBar bar) {}
                @Override public void onStopTrackingTouch(SeekBar bar) {}
            });
            screen.fill(controls, seek);
            frame.addView(controls, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
            show();
        } catch (Exception e) {
            release();
            screen.toast("Video cannot be played.");
        }
    }

    private void show() {
        ImageView back = screen.tool(R.drawable.close, "Close preview", this::close);
        back.setBackground(screen.shape(0xaa101517, 24));
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(screen.dp(48), screen.dp(48),
                Gravity.TOP | Gravity.END);
        p.setMargins(0, screen.dp(30), screen.dp(12), 0);
        frame.addView(back, p);
        dialog.show();
    }

    private void tick() {
        if (!ready) return;
        seek.setProgress(player.getCurrentPosition());
        seek.postDelayed(this::tick, 500);
    }

    private void fit() {
        if (!ready || player.getVideoHeight() == 0) return;
        float w = texture.getWidth(), h = texture.getHeight();
        float ratio = player.getVideoWidth() * h / (player.getVideoHeight() * w);
        Matrix m = new Matrix();
        m.setScale(Math.min(ratio, 1), Math.min(1 / ratio, 1), w/2, h/2);
        texture.setTransform(m);
    }

    void close() { dialog.dismiss(); }

    private void release() {
        ready = false;
        if (player != null) player.release();
        player = null;
        if (surface != null) surface.release();
        surface = null;
        if (vault != null) try { vault.close(); } catch (IOException ignored) {}
        vault = null;
        frame.removeAllViews();
    }
}
