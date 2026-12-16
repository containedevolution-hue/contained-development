package org.containeddevelopment.cd;

import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.regex.*;

final class Layers {
  private static final Pattern PARAM = Pattern.compile("([XYZE])([+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+))");

  private static void little(DataOutputStream out, int value) throws IOException {
    out.writeInt(Integer.reverseBytes(value));
  }

  static String extract(File input, File preview, String timing, boolean requested)
      throws IOException {
    File body = new File(preview.getParentFile(), "segments.tmp");
    List<Integer> ends = new ArrayList<>();
    int vertices = 0;
    boolean support = false, hasSupport = false;
    boolean layer = false, relativeE = false, relativeXYZ = false;
    double x = 0, y = 0, z = 0, e = 0;
    String estimate = "";
    try (BufferedReader reader = new BufferedReader(new FileReader(input));
        DataOutputStream out =
            new DataOutputStream(new BufferedOutputStream(new FileOutputStream(body)))) {
      for (String line; (line = reader.readLine()) != null; ) {
        String lower = line.toLowerCase(Locale.ROOT);
        if (lower.startsWith(";") && lower.contains("total estimated time:"))
          estimate =
              line.substring(
                      lower.indexOf("total estimated time:") + "total estimated time:".length())
                  .trim();
        if (lower.startsWith(";")
            && lower.contains("estimated printing time (normal mode)")
            && line.contains("=")) estimate = line.substring(line.indexOf('=') + 1).trim();
        if (line.equals(";LAYER_CHANGE")
            || line.equals("; CHANGE_LAYER")
            || line.equals(";CHANGE_LAYER")) {
          if (vertices > 0 && layer && (ends.isEmpty() || ends.get(ends.size() - 1) != vertices))
            ends.add(vertices);
          layer = true;
          continue;
        }
        if (lower.startsWith(";type:") || lower.startsWith("; feature:"))
          support = lower.substring(lower.indexOf(':') + 1).trim().startsWith("support");
        int cut = line.indexOf(';');
        if (cut >= 0) line = line.substring(0, cut);
        line = line.trim();
        if (line.equals("M83")) relativeE = true;
        if (line.equals("M82")) relativeE = false;
        if (line.equals("G90")) relativeXYZ = false;
        if (line.equals("G91")) relativeXYZ = true;
        boolean reset = line.startsWith("G92 ");
        if (!reset && !line.startsWith("G1 ") && !line.startsWith("G0 ")) continue;
        double nx = x, ny = y, nz = z, ne = e;
        Matcher m = PARAM.matcher(line);
        while (m.find()) {
          double val = Double.parseDouble(m.group(2));
          switch (m.group(1)) {
            case "X":
              nx = val + (relativeXYZ && !reset ? x : 0);
              break;
            case "Y":
              ny = val + (relativeXYZ && !reset ? y : 0);
              break;
            case "Z":
              nz = val + (relativeXYZ && !reset ? z : 0);
              break;
            case "E":
              ne = val + (relativeE && !reset ? e : 0);
              break;
            default:
              break;
          }
        }
        if (layer && !reset && ne > e && (nx != x || ny != y)) {
          if (vertices >= 6000000)
            throw new IOException("This print exceeds the phone preview limit.");
          int rgb = support ? 0xffa99c13 : 0xff2563d6;
          little(out, Float.floatToIntBits((float) x));
          little(out, Float.floatToIntBits((float) y));
          little(out, Float.floatToIntBits((float) z));
          little(out, rgb);
          little(out, Float.floatToIntBits((float) nx));
          little(out, Float.floatToIntBits((float) ny));
          little(out, Float.floatToIntBits((float) nz));
          little(out, rgb);
          hasSupport |= support;
          vertices += 2;
        }
        x = nx;
        y = ny;
        z = nz;
        e = ne;
      }
    }
    if (vertices == 0) throw new IOException("The slicer returned no printable layers.");
    if (ends.isEmpty() || ends.get(ends.size() - 1) != vertices) ends.add(vertices);
    try (DataOutputStream output =
        new DataOutputStream(new BufferedOutputStream(new FileOutputStream(preview)))) {
      little(output, ends.size());
      for (Integer end : ends) little(output, end);
      Files.copy(body.toPath(), output);
    } finally {
      body.delete();
    }
    if (timing != null) {
      Matcher duration = Pattern.compile("(?:^|[|;])time=([^|;]+)").matcher(timing);
      if (duration.find() && !duration.group(1).trim().isEmpty())
        estimate = duration.group(1).trim();
    }
    String time =
        estimate.isEmpty() ? "Time estimate unavailable" : "Estimated print time: " + estimate;
    return time
        + " · "
        + ends.size()
        + " layers\n"
        + (hasSupport
            ? "Supports generated · teal in preview"
            : requested
                ? "Automatic supports enabled · none generated for this orientation"
                : "Supports off");
  }
}
