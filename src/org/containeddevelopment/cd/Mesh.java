package org.containeddevelopment.cd;

import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.util.Locale;

final class Mesh {
  final double[] size = new double[3];

  Mesh(File file) throws IOException {
    try (RandomAccessFile data = new RandomAccessFile(file, "rw")) {
      if (data.length() < 134 || data.length() > 256L * 1024 * 1024)
        throw new IOException("Choose a smaller, valid model.");
      ByteBuffer buffer =
          data.getChannel()
              .map(FileChannel.MapMode.READ_WRITE, 0, data.length())
              .order(ByteOrder.LITTLE_ENDIAN);
      long count = Integer.toUnsignedLong(buffer.getInt(80));
      if (count == 0 || 84 + count * 50 != data.length())
        throw new IOException("The model contains invalid triangles.");
      double[] low = {Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY};
      double[] high = {-low[0], -low[1], -low[2]};
      for (int offset = 84; offset < buffer.capacity(); offset += 50)
        for (int i = 0; i < 9; i++) {
          double value = buffer.getFloat(offset + 12 + i * 4);
          if (!Double.isFinite(value)) throw new IOException("Invalid model coordinates.");
          int axis = i % 3;
          low[axis] = Math.min(low[axis], value);
          high[axis] = Math.max(high[axis], value);
        }
      double[] shift = {(low[0] + high[0]) / 2, (low[1] + high[1]) / 2, low[2]};
      for (int i = 0; i < 3; i++) size[i] = high[i] - low[i];
      for (int offset = 84; offset < buffer.capacity(); offset += 50)
        for (int i = 0; i < 9; i++) {
          int at = offset + 12 + i * 4;
          buffer.putFloat(at, (float) (buffer.getFloat(at) - shift[i % 3]));
        }
    }
  }

  static Mesh transformed(
      File source, File target, double scale, double x, double y, double z, double angle)
      throws IOException {
    java.nio.file.Files.copy(source.toPath(), target.toPath());
    double c = Math.cos(angle), s = Math.sin(angle), t = 1 - c;
    try (RandomAccessFile file = new RandomAccessFile(target, "rw")) {
      ByteBuffer buf =
          file.getChannel()
              .map(FileChannel.MapMode.READ_WRITE, 0, file.length())
              .order(ByteOrder.LITTLE_ENDIAN);
      for (int offset = 84; offset < buf.capacity(); offset += 50)
        for (int j = 0; j < 4; j++) {
          int at = offset + 12 * j;
          double f = j == 0 ? 1 : scale;
          double a = buf.getFloat(at) * f,
              b = buf.getFloat(at + 4) * f,
              d = buf.getFloat(at + 8) * f;
          double dot = x * a + y * b + z * d;
          buf.putFloat(at, (float) (a * c + (y * d - z * b) * s + x * dot * t));
          buf.putFloat(at + 4, (float) (b * c + (z * a - x * d) * s + y * dot * t));
          buf.putFloat(at + 8, (float) (d * c + (x * b - y * a) * s + z * dot * t));
        }
    }
    return new Mesh(target);
  }

  boolean fits() {
    for (double extent : size) if (extent <= 0 || extent > 220.001) return false;
    return true;
  }

  String axes() {

    return String.format(Locale.US, "X %.1f · Y %.1f · Z %.1f mm", size[0], size[1], size[2]);
  }

  String label() {
    return String.format(Locale.US, "%.1f × %.1f × %.1f mm", size[0], size[1], size[2]);
  }
}
