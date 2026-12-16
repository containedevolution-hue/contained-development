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

  static Mesh resized(File original, File target, double factor) throws IOException {
    java.nio.file.Files.copy(original.toPath(), target.toPath());
    try (RandomAccessFile file = new RandomAccessFile(target, "rw")) {
      ByteBuffer buffer =
          file.getChannel()
              .map(FileChannel.MapMode.READ_WRITE, 0, file.length())
              .order(ByteOrder.LITTLE_ENDIAN);
      for (int offset = 84; offset < buffer.capacity(); offset += 50)
        for (int i = 0; i < 9; i++) {
          int at = offset + 12 + i * 4;
          buffer.putFloat(at, (float) (buffer.getFloat(at) * factor));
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
