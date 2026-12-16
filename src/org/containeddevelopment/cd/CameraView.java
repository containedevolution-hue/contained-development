package org.containeddevelopment.cd;

import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.util.concurrent.atomic.AtomicBoolean;

final class CameraView {
  private final PlateActivity activity;
  private final AtomicBoolean drawing = new AtomicBoolean();
  private volatile boolean closed;
  private volatile HttpURLConnection connection;
  private AlertDialog dialog;
  private ImageView image;
  private TextView status;

  CameraView(PlateActivity activity) {
    this.activity = activity;
  }

  void open() {
    LinearLayout box = new LinearLayout(activity);
    box.setOrientation(LinearLayout.VERTICAL);
    image = new ImageView(activity);
    box.addView(image, -1, activity.dp(220));
    status = activity.text("Connecting to the printer camera…", 16);
    box.addView(status);
    dialog = new AlertDialog.Builder(activity).setTitle("Adventurer 5M Pro camera")
        .setView(box).setNegativeButton("Close", null).create();
    dialog.setOnDismissListener(d -> {
      closed = true;
      HttpURLConnection stream = connection;
      if (stream != null) new Thread(stream::disconnect).start();
    });
    dialog.show();
    new Thread(this::stream, "CD camera").start();
  }

  void close() {
    if (dialog != null) dialog.dismiss();
  }

  private void stream() {
    try {
      connection = activity.printer().camera();
      if (closed) return;
      if (connection.getResponseCode() != 200) throw new IOException("Camera unavailable");
      try (BufferedInputStream input = new BufferedInputStream(connection.getInputStream(), 32768)) {
        ByteArrayOutputStream frame = new ByteArrayOutputStream(65536);
        boolean collecting = false;
        int previous = -1, skipped = 0;
        while (!closed) {
          int b = input.read();
          if (b < 0) throw new IOException("Stream ended");
          if (!collecting && previous == 255 && b == 216) {
            collecting = true;
            frame.reset();
            frame.write(255);
            skipped = 0;
          }
          if (collecting) {
            frame.write(b);
            if (frame.size() > 4 * 1024 * 1024) throw new IOException("Invalid frame");
            if (previous == 255 && b == 217) {
              collecting = false;
              if (drawing.compareAndSet(false, true)) {
                byte[] bytes = frame.toByteArray();
                Bitmap bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                if (bitmap == null) throw new IOException("Invalid camera image");
                activity.ui(() -> {
                  if (!closed) {
                    image.setImageBitmap(bitmap);
                    status.setText("Live");
                  }
                  drawing.set(false);
                });
              }
            }
          } else if (++skipped > 65536) throw new IOException("Missing camera image");
          previous = b;
        }
      }
    } catch (Exception e) {
      activity.ui(() -> {
        if (!closed) {
          image.setImageDrawable(null);
          status.setText("Camera unavailable. Check camera access on the printer and reopen this view.");
        }
      });
    } finally {
      if (connection != null) connection.disconnect();
    }
  }
}
