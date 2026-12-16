package org.containeddevelopment.cd;

import android.content.Context;
import android.net.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

final class Printer {
  final String host, serial, code;

  private final Network wifi;

  Printer(Context context, String host, String serial, String code) throws IOException {
    wifi = wifiNetwork(context);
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

  private static Network wifiNetwork(Context context) throws IOException {
    ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
    for (Network network : manager.getAllNetworks()) {
      NetworkCapabilities caps = manager.getNetworkCapabilities(network);
      if (caps != null
          && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
          && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) return network;
    }
    throw new IOException("Connect your phone to the printer’s Wi-Fi network.");
  }

  static Map<String, String> discover(Context context) throws IOException {
    Network wifi = wifiNetwork(context);
    ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
    LinkProperties link = manager.getLinkProperties(wifi);
    if (link == null) throw new IOException("Wi-Fi disconnected. Search again.");
    Set<InetAddress> destinations = new LinkedHashSet<>();
    InetAddress local = null;
    for (LinkAddress address : link.getLinkAddresses()) {
      if (!(address.getAddress() instanceof Inet4Address)) continue;
      local = address.getAddress();
      int prefix = address.getPrefixLength();
      if (prefix < 31) {
        byte[] bytes = local.getAddress();
        for (int bit = prefix; bit < 32; bit++) bytes[bit / 8] |= (byte) (1 << (7 - bit % 8));
        destinations.add(InetAddress.getByAddress(bytes));
      }
      break;
    }
    if (local == null) throw new IOException("Wi-Fi has no IPv4 address yet. Search again.");
    destinations.add(InetAddress.getByName("255.255.255.255"));
    destinations.add(InetAddress.getByName("225.0.0.9"));
    Map<String, String> found = new LinkedHashMap<>();
    try (DatagramSocket socket = new DatagramSocket(null)) {
      wifi.bindSocket(socket);
      socket.bind(new InetSocketAddress(local, 0));
      socket.setBroadcast(true);
      for (int attempt = 0; attempt < 3 && found.isEmpty(); attempt++) {
        boolean sent = false;
        for (InetAddress target : destinations)
          for (int port : new int[] {19000, 48899, 8899}) {
            try {
              socket.send(new DatagramPacket(new byte[0], 0, target, port));
              sent = true;
            } catch (IOException ignored) {
            }
          }
        if (!sent) throw new IOException("Wi-Fi is unavailable. Search again.");
        long end = android.os.SystemClock.elapsedRealtime() + 1600;
        while (android.os.SystemClock.elapsedRealtime() < end) {
          socket.setSoTimeout((int) Math.max(1, end - android.os.SystemClock.elapsedRealtime()));
          byte[] bytes = new byte[512];
          DatagramPacket reply = new DatagramPacket(bytes, bytes.length);
          try {
            socket.receive(reply);
          } catch (SocketTimeoutException done) {
            break;
          }
          if (reply.getLength() < 276 || bytes[136] != 0 || bytes[137] != 36) continue;
          int i = 146;
          while (i < 274 && bytes[i] != 0) i++;
          String serial = new String(bytes, 146, i - 146, StandardCharsets.US_ASCII).trim();
          if (serial.matches("[A-Za-z0-9_-]{1,80}"))
            found.put(reply.getAddress().getHostAddress(), serial);
        }
      }
    }
    return found;
  }

  private HttpURLConnection connection(String path) throws IOException {
    HttpURLConnection conn =
        (HttpURLConnection)
            wifi.openConnection(new URL("http", host, 8898, path), java.net.Proxy.NO_PROXY);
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

  void control(String command, JSONObject args) throws Exception {
    request("/control", new JSONObject().put("payload", new JSONObject().put("cmd", command).put("args", args)));
  }

  static boolean active(String state) {
    return Arrays.asList("printing", "pause", "paused", "pausing", "heating", "preparing", "preheat").contains(state.toLowerCase(Locale.ROOT));
  }

  HttpURLConnection camera() throws Exception {
    String address = status().optString("cameraStreamUrl");
    if (address.isEmpty()) {
      control("streamCtrl_cmd", new JSONObject().put("action", "open"));
      for (int i = 0; i < 4 && address.isEmpty(); i++) {
        Thread.sleep(500);
        address = status().optString("cameraStreamUrl");
      }
    }
    URL url = address.isEmpty() ? new URL("http", host, 8080, "/?action=stream") : new URL(address);
    if (!url.getProtocol().equals("http") || !url.getHost().equals(host) || url.getUserInfo() != null)
      throw new IOException("The camera address does not match the paired printer.");
    HttpURLConnection c = (HttpURLConnection) wifi.openConnection(url, java.net.Proxy.NO_PROXY);
    c.setInstanceFollowRedirects(false);
    c.setConnectTimeout(4000);
    c.setReadTimeout(6000);
    return c;
  }

  static boolean idle(JSONObject detail) {
    String state = detail.optString("status");
    return state.equalsIgnoreCase("ready")
        || state.equalsIgnoreCase("cancel")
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
