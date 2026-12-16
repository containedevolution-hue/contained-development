package org.containeddevelopment.cd;

import android.graphics.*;
import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.util.*;

final class Thumbnails {
  static void render(File stl, File png) throws IOException {
    Bitmap image = draw(stl, 128, 96);
    try (OutputStream out = new FileOutputStream(png)) {
      image.compress(Bitmap.CompressFormat.PNG, 100, out);
    } finally {
      image.recycle();
    }
  }

  static byte[] forPrinter(File stl, int width, int height) throws IOException {
    Bitmap image = draw(stl, width, height);
    int[] pixels = new int[width * height];
    image.getPixels(pixels, 0, width, 0, 0, width, height);
    image.recycle();
    byte[] rgba = new byte[pixels.length * 4];
    int i = 0;
    for (int y = height - 1; y >= 0; y--)
      for (int x = 0; x < width; x++) {
        int argb = pixels[y * width + x];
        rgba[i++] = (byte) (argb >> 16);
        rgba[i++] = (byte) (argb >> 8);
        rgba[i++] = (byte) argb;
        rgba[i++] = (byte) (argb >>> 24);
      }
    return rgba;
  }

  private static Bitmap draw(File stl, int width, int height) throws IOException {
    try (RandomAccessFile file = new RandomAccessFile(stl, "r")) {
      if (file.length() < 134 || file.length() > 256L << 20)
        throw new IOException("Invalid model preview.");
      ByteBuffer buf =
          file.getChannel()
              .map(FileChannel.MapMode.READ_ONLY, 0, file.length())
              .order(ByteOrder.LITTLE_ENDIAN);
      int count = buf.getInt(80);
      if (count <= 0 || 84L + 50L * count != file.length())
        throw new IOException("Invalid model triangles.");
      int step = Math.max(1, (count + 8999) / 9000);
      ArrayList<float[]> faces = new ArrayList<>();
      float minX = Float.POSITIVE_INFINITY, minY = minX, maxX = -minX, maxY = -minX;
      for (int face = 0; face < count; face += step) {
        float[] tri = new float[8];
        int p = 84 + face * 50;
        for (int j = 0; j < 3; j++) {
          float x = buf.getFloat(p + 12 + j * 12),
              y = buf.getFloat(p + 16 + j * 12),
              z = buf.getFloat(p + 20 + j * 12);
          float u = (x + y) * .7071f, v = (x - y) * .4082f - z * .8165f;
          tri[j * 2] = u;
          tri[j * 2 + 1] = v;
          tri[6] += x - y + z;
          minX = Math.min(minX, u);
          maxX = Math.max(maxX, u);
          minY = Math.min(minY, v);
          maxY = Math.max(maxY, v);
        }
        float light =
            buf.getFloat(p) * .2f - buf.getFloat(p + 4) * .4f + buf.getFloat(p + 8) * .85f;
        tri[7] = Math.max(0, Math.min(1, light));
        faces.add(tri);
      }
      float scale =
          Math.min(
              (width - 12) / Math.max(.001f, maxX - minX),
              (height - 14) / Math.max(.001f, maxY - minY));
      float dx = width * .5f - (maxX + minX) * .5f * scale,
          dy = height * .5f - (maxY + minY) * .5f * scale;
      faces.sort(Comparator.comparingDouble(f -> f[6]));
      Bitmap image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
      Canvas canvas = new Canvas(image);
      canvas.drawColor(0xffeeeae1);
      Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
      for (float[] tri : faces) {
        float l = tri[7];
        paint.setColor(Color.rgb((int) (180 + 63 * l), (int) (102 + 60 * l), (int) (48 + 44 * l)));
        Path p = new Path();
        p.moveTo(dx + tri[0] * scale, dy + tri[1] * scale);
        p.lineTo(dx + tri[2] * scale, dy + tri[3] * scale);
        p.lineTo(dx + tri[4] * scale, dy + tri[5] * scale);
        p.close();
        canvas.drawPath(p, paint);
      }
      return image;
    }
  }
}
