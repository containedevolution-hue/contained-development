package org.containeddevelopment.cd;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

final class Printer {
  final String host, serial, code;

  Printer(String host, String serial, String code) throws IOException {
    this.host = host.trim();
    this.serial = serial.trim();
    this.code = code.trim();
    if (!android.util.Patterns.IP_ADDRESS.matcher(this.host).matches()
        || this.host.contains(":")
        || !InetAddress.getByName(this.host).isSiteLocalAddress())
      throw new IOException("Enter the printer’s local Wi-Fi address.");
    if (!this.serial.matches("[A-Za-z0-9_-]{1,80}") || !this.code.matches("[A-Za-z0-9_-]{1,80}"))
      throw new IOException("Enter the serial number and printer access code.");
  }

  static Map<String, String> discover() throws IOException {
    Map<String, String> found = new LinkedHashMap<>();
    try (DatagramSocket socket = new DatagramSocket()) {
      socket.setBroadcast(true);
      byte[] probe = {0};
      for (String dest : new String[] {"255.255.255.255", "225.0.0.9"}) {
        socket.send(
            new DatagramPacket(
                probe, 1, InetAddress.getByName(dest), dest.startsWith("225") ? 19000 : 48899));
      }
      long end = android.os.SystemClock.elapsedRealtime() + 2400;
      while (android.os.SystemClock.elapsedRealtime() < end) {
        socket.setSoTimeout((int) Math.max(1, end - android.os.SystemClock.elapsedRealtime()));
        byte[] bytes = new byte[512];
        DatagramPacket response = new DatagramPacket(bytes, bytes.length);
        try {
          socket.receive(response);
        } catch (SocketTimeoutException expected) {
          break;
        }
        if (response.getLength() < 276 || bytes[136] != 0 || bytes[137] != 36) continue;
        int i = 146;
        while (i < 274 && bytes[i] != 0) i++;
        found.put(
            response.getAddress().getHostAddress(),
            new String(bytes, 146, i - 146, StandardCharsets.US_ASCII).trim());
      }
    }
    return found;
  }

  private HttpURLConnection connection(String path) throws IOException {
    HttpURLConnection conn =
        (HttpURLConnection)
            new URL("http", host, 8898, path).openConnection(java.net.Proxy.NO_PROXY);
    conn.setInstanceFollowRedirects(false);
    conn.setConnectTimeout(3500);
    conn.setReadTimeout(10000);
    conn.setRequestMethod("POST");
    conn.setDoOutput(true);
    return conn;
  }

  private JSONObject response(HttpURLConnection c) throws Exception {
    if (c.getResponseCode() != 200)
      throw new IOException("Printer returned HTTP " + c.getResponseCode());
    try (InputStream input = c.getInputStream()) {
      ByteArrayOutputStream bytes = new ByteArrayOutputStream();
      byte[] buf = new byte[4096];
      int n;
      while ((n = input.read(buf)) != -1) {
        if (bytes.size() + n > 512000) throw new IOException("Invalid printer reply.");
        bytes.write(buf, 0, n);
      }
      JSONObject json = new JSONObject(bytes.toString("UTF-8"));
      if (json.getInt("code") != 0)
        throw new IOException(
            "Printer declined: " + json.optString("message", "Check LAN mode and access code."));
      return json;
    }
  }

  JSONObject request(String path, JSONObject fields) throws Exception {
    fields.put("serialNumber", serial).put("checkCode", code);
    HttpURLConnection conn = connection(path);
    try {
      conn.setRequestProperty("Content-Type", "application/json");
      byte[] data = fields.toString().getBytes(StandardCharsets.UTF_8);
      conn.setFixedLengthStreamingMode(data.length);
      try (OutputStream out = conn.getOutputStream()) {
        out.write(data);
      }
      return response(conn);
    } finally {
      conn.disconnect();
    }
  }

  JSONObject status() throws Exception {
    JSONObject detail = request("/detail", new JSONObject()).getJSONObject("detail");
    if (detail.optInt("pid") != 36) throw new IOException("Select a Flashforge Adventurer 5M Pro.");
    return detail;
  }

  static boolean idle(JSONObject detail) {
    String state = detail.optString("status");
    return state.equalsIgnoreCase("ready")
        || state.equalsIgnoreCase("completed")
        || state.equalsIgnoreCase("idle");
  }

  void send(File file, String name) throws Exception {
    if (!idle(status())) throw new IOException("The printer is occupied. Check its screen.");
    String boundary = "CD" + UUID.randomUUID().toString().replace("-", "");
    byte[] head =
        ("--"
                + boundary
                + "\r\nContent-Disposition: form-data; name=\"gcodeFile\"; filename=\""
                + name
                + "\"\r\nContent-Type: application/octet-stream\r\n\r\n")
            .getBytes(StandardCharsets.US_ASCII);
    byte[] tail = ("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.US_ASCII);
    HttpURLConnection conn = connection("/uploadGcode");
    try {
      conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
      conn.setRequestProperty("serialNumber", serial);
      conn.setRequestProperty("checkCode", code);
      conn.setRequestProperty("fileSize", Long.toString(file.length()));
      conn.setRequestProperty("printNow", "false");
      conn.setRequestProperty("levelingBeforePrint", "true");
      conn.setFixedLengthStreamingMode(head.length + file.length() + tail.length);
      try (OutputStream out = conn.getOutputStream()) {
        out.write(head);
        java.nio.file.Files.copy(file.toPath(), out);
        out.write(tail);
      }
      response(conn);
    } finally {
      conn.disconnect();
    }
    if (!idle(status())) throw new IOException("The job was uploaded. The printer is occupied.");
    request("/printGcode", new JSONObject().put("fileName", name).put("levelingBeforePrint", true));
  }
}
