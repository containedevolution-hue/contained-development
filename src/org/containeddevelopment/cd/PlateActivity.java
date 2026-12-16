package org.containeddevelopment.cd;

import android.app.*;
import android.content.*;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.view.*;
import android.webkit.*;
import android.widget.*;
import com.mobileslicer.nativebridge.NativeEngineBridge;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;
import org.json.*;

public final class PlateActivity extends Activity {
  final ExecutorService worker = Executors.newSingleThreadExecutor(),
      network = Executors.newSingleThreadExecutor();
  final Handler handler = new Handler(Looper.getMainLooper());
  final Map<String, Item> items = new LinkedHashMap<>();
  final List<Item> folder = new ArrayList<>();
  final Set<String> thumbnailAttempts = new HashSet<>();
  HorizontalScrollView gallery;
  boolean thumbnailBusy, layerReady;
  final int ink = 0xff262922, paper = 0xfff4f1ea, orange = 0xfff18b43;
  SharedPreferences prefs;
  LinearLayout root, strip;
  WebView view;
  TextView title, detail, note;
  Button action, printerButton;
  SeekBar layer;

  Button previewMode;

  TextView layerNumber;

  boolean showingLayers;

  Item current;
  Mesh mesh;
  File work, gcode;
  Button resizeButton;
  String originalId;
  Mesh originalMesh;
  String supports = "Off";
  String meshId = "", estimate = "", networkState = "Pair printer";
  boolean working, prepared, ready, polling, sending;
  int revision;

  static class Item {
    final Uri uri;
    final String name;
    final long modified;

    Item(Uri u, String n, long m) {
      uri = u;
      name = n;
      modified = m;
    }
  }

  int dp(float n) {
    return Math.round(getResources().getDisplayMetrics().density * n);
  }

  TextView text(String value, int size) {
    TextView t = new TextView(this);
    t.setText(value);
    t.setTextSize(size);
    t.setTextColor(ink);
    return t;
  }

  Button button(String value, Runnable fn) {
    Button b = new Button(this);
    b.setAllCaps(false);
    b.setText(value);
    b.setTextColor(ink);
    b.setOnClickListener(v -> fn.run());
    return b;
  }

  String saved(String k) {
    return prefs.getString(k, "");
  }

  void put(String k, String v) {
    prefs.edit().putString(k, v).apply();
  }

  void message(String value) {
    note.setText(value);
  }

  void ui(Runnable r) {
    runOnUiThread(
        () -> {
          if (!isDestroyed() && !isFinishing()) r.run();
        });
  }

  String error(Throwable e) {
    return e.getMessage() == null ? "The operation could not be completed." : e.getMessage();
  }

  static String id() {
    return UUID.randomUUID().toString();
  }

  static boolean supported(String name) {
    return name.toLowerCase(Locale.ROOT).matches(".*\\.(stl|3mf|zip)$");
  }

  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    getWindow()
        .getDecorView()
        .setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);

    prefs = getSharedPreferences("cd", MODE_PRIVATE);
    work = new File(getCacheDir(), "plate-" + id());
    work.mkdirs();
    File[] abandoned =
        getCacheDir()
            .listFiles(
                f ->
                    f.isDirectory()
                        && f.getName().startsWith("plate-")
                        && System.currentTimeMillis() - f.lastModified() > 86400000L);
    if (abandoned != null)
      worker.execute(
          () -> {
            for (File f : abandoned) eraseWork(f);
          });
    root = new LinearLayout(this);
    root.setOrientation(1);
    root.setBackgroundColor(paper);
    root.setOnApplyWindowInsetsListener(
        (v, in) -> {
          v.setPadding(
              dp(12),
              in.getSystemWindowInsetTop() + dp(4),
              dp(12),
              in.getSystemWindowInsetBottom() + dp(4));
          return in;
        });
    setContentView(root);
    LinearLayout header = new LinearLayout(this);
    header.setGravity(Gravity.CENTER_VERTICAL);
    root.addView(header);
    TextView brand = text("CD", 28);
    brand.setTypeface(Typeface.DEFAULT, 1);
    brand.setOnClickListener(
        v ->
            new AlertDialog.Builder(this)
                .setTitle("Contained Development")
                .setMessage("CD 0.1.3 · Open-source Android printing")
                .setPositiveButton("Close", null)
                .show());
    header.addView(brand);
    printerButton = button("Adventurer 5M Pro · " + networkState, () -> findPrinter());
    header.addView(printerButton, new LinearLayout.LayoutParams(0, -2, 1));
    view = new WebView(this);
    view.getSettings().setJavaScriptEnabled(true);
    view.getSettings().setAllowFileAccess(false);
    view.getSettings().setAllowContentAccess(false);
    view.addJavascriptInterface(new Display(), "CD");
    view.setWebViewClient(
        new WebViewClient() {
          @Override
          public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
            return true;
          }

          @Override
          public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
            Uri u = r.getUrl();
            String path = u.getPath();
            try {
              if ("https".equals(u.getScheme())
                  && "plate.invalid".equals(u.getHost())
                  && path != null) {
                if (path.matches("/(mesh|layers)/[a-f0-9-]{36}")) {
                  String[] parts = path.split("/");
                  return new WebResourceResponse(
                      "application/octet-stream",
                      null,
                      new FileInputStream(
                          new File(
                              work, parts[2] + (parts[1].equals("mesh") ? ".stl" : ".layers"))));
                }
                if (path.equals("/plate.html") || path.equals("/viewer.js"))
                  return new WebResourceResponse(
                      path.endsWith("js") ? "application/javascript" : "text/html",
                      "UTF-8",
                      getAssets().open(path.substring(1)));
              }
            } catch (IOException ignored) {
            }
            return new WebResourceResponse(
                "text/plain",
                "UTF-8",
                404,
                "Missing",
                Collections.emptyMap(),
                new ByteArrayInputStream(new byte[0]));
          }
        });
    root.addView(view, new LinearLayout.LayoutParams(-1, 0, 1));
    view.loadUrl("https://plate.invalid/plate.html");

    previewMode = button("View layers", () -> setLayerMode(!showingLayers));

    root.addView(previewMode);

    previewMode.setVisibility(View.GONE);

    layerNumber = text("", 14);

    root.addView(layerNumber);

    layerNumber.setVisibility(View.GONE);

    layer = new SeekBar(this);
    root.addView(layer);
    layer.setVisibility(View.GONE);
    layer.setOnSeekBarChangeListener(
        new SeekBar.OnSeekBarChangeListener() {
          public void onStartTrackingTouch(SeekBar b) {}

          public void onStopTrackingTouch(SeekBar b) {}

          public void onProgressChanged(SeekBar b, int progress, boolean user) {

            if (user) {
              layerNumber.setText("Layers 1–" + (progress + 1) + " of " + (b.getMax() + 1));
              js("layer(" + progress + ")");
            }
          }
        });
    title = text("Your build plate", 21);
    title.setSingleLine(true);
    title.setTypeface(Typeface.DEFAULT, 1);
    root.addView(title);
    detail = text("220 × 220 × 220 mm", 15);
    root.addView(detail);
    resizeButton = button("Resize", this::resize);
    root.addView(resizeButton);
    resizeButton.setVisibility(View.GONE);
    gallery = new HorizontalScrollView(this);
    strip = new LinearLayout(this);
    gallery.addView(strip);
    root.addView(gallery);
    gallery.setOnScrollChangeListener((v, x, y, oldX, oldY) -> nextThumbnail());
    LinearLayout files = new LinearLayout(this);
    root.addView(files);
    files.addView(button("Open file", () -> pick(false)));
    files.addView(button("Model folder", () -> pick(true)));
    files.addView(button("Setup", this::setup));
    note = text("", 15);
    root.addView(note);
    action = button("Prepare print", this::primary);
    action.setBackgroundTintList(ColorStateList.valueOf(orange));
    root.addView(action);
    refresh();
    Item intentItem = incoming(getIntent());
    reload(intentItem);
  }

  private static void eraseWork(File f) {
    File[] children = f.listFiles();
    if (children != null) for (File child : children) eraseWork(child);
    f.delete();
  }

  void js(String code) {
    if (ready) view.evaluateJavascript(code, null);
  }

  void setLayerMode(boolean on) {

    showingLayers = on;

    layer.setVisibility(on ? View.VISIBLE : View.GONE);

    layerNumber.setVisibility(on ? View.VISIBLE : View.GONE);

    previewMode.setVisibility(layerReady ? View.VISIBLE : View.GONE);

    previewMode.setText(on ? "View solid model" : "View layers");

    layerNumber.setText("Layers 1–" + (layer.getProgress() + 1) + " of " + (layer.getMax() + 1));

    js("showLayerMode(" + on + ")");
  }

  public final class Display {

    @JavascriptInterface
    public void selection(String token, boolean selected) {

      ui(
          () -> {
            if (mesh != null && meshId.equals(token)) {
              detail.setText(selected ? "Selected · " + mesh.axes() : mesh.label());
              resizeButton.setVisibility(selected ? View.VISIBLE : View.GONE);
            }
          });
    }

    @JavascriptInterface
    public void ready() {
      ui(
          () -> {
            ready = true;
            if (!meshId.isEmpty()) js("showModel(" + JSONObject.quote(meshId) + ")");
          });
    }

    @JavascriptInterface
    public void viewerError(String s) {
      ui(() -> message(s));
    }

    @JavascriptInterface
    public void layerCount(String token, int n) {
      ui(
          () -> {
            if (prepared && token.equals(meshId)) {
              layerReady = true;
              refresh();
              layer.setMax(Math.max(n - 1, 0));
              layer.setProgress(Math.max(n - 1, 0));

              setLayerMode(false);
            }
          });
    }

    @JavascriptInterface
    public void thumbnail(String token, String png) {
      ui(
          () -> {
            if (current == null || !meshId.equals(token) || png.length() > 200000) return;
            try {
              Files.write(thumb(current).toPath(), android.util.Base64.decode(png, 0));
              drawItems();
            } catch (Exception ignored) {
            }
          });
    }
  }

  File thumb(Item item) {
    return new File(
        getCacheDir(),
        "cd-preview-"
            + UUID.nameUUIDFromBytes(
                (item.uri.toString() + item.modified).getBytes(StandardCharsets.UTF_8))
            + ".png");
  }

  void refresh() {
    boolean pending = !saved("pending").isEmpty();
    action.setText(
        sending
            ? "Sending…"
            : pending
                ? "Check print status"
                : working ? "Preparing…" : prepared ? "Print" : "Prepare print");
    action.setEnabled(
        !working
            && !sending
            && (pending || mesh != null && mesh.fits() && (!prepared || layerReady)));
    printerButton.setText("Adventurer 5M Pro · " + networkState);
  }

  void pick(boolean tree) {
    if (working || sending) return;
    Intent i = new Intent(tree ? Intent.ACTION_OPEN_DOCUMENT_TREE : Intent.ACTION_OPEN_DOCUMENT);
    if (!tree) i.addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
    i.addFlags(
        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
    startActivityForResult(i, tree ? 2 : 1);
  }

  void grant(Uri uri) {
    try {
      getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
    } catch (SecurityException ignored) {
    }
  }

  @Override
  public void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (result != RESULT_OK || data == null || data.getData() == null) return;
    Uri uri = data.getData();
    grant(uri);
    if (request == 2) {
      put("folder", uri.toString());
      reload(null);
    } else if (request == 1) reload(item(uri));
  }

  @Override
  public void onNewIntent(Intent i) {
    super.onNewIntent(i);
    setIntent(i);
    Item item = incoming(i);
    if (item != null && !sending) reload(item);
  }

  Item incoming(Intent i) {
    Uri uri =
        Intent.ACTION_SEND.equals(i.getAction())
            ? i.getParcelableExtra(Intent.EXTRA_STREAM)
            : Intent.ACTION_VIEW.equals(i.getAction()) ? i.getData() : null;
    if (uri == null || !"content".equals(uri.getScheme())) return null;
    grant(uri);
    return item(uri);
  }

  Item item(Uri uri) {
    String name = uri.getLastPathSegment();
    try (Cursor c =
        getContentResolver()
            .query(uri, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
      if (c != null && c.moveToFirst()) name = c.getString(0);
    } catch (Exception ignored) {
    }
    return new Item(uri, name == null ? "Model" : name, 0);
  }

  List<Item> folderItems() throws Exception {
    List<Item> rows = new ArrayList<>();
    String location = saved("folder");
    if (location.isEmpty()) return rows;
    Uri tree = Uri.parse(location),
        children =
            DocumentsContract.buildChildDocumentsUriUsingTree(
                tree, DocumentsContract.getTreeDocumentId(tree));
    try (Cursor c =
        getContentResolver()
            .query(
                children,
                new String[] {"document_id", "_display_name", "last_modified"},
                null,
                null,
                null)) {
      if (c != null)
        while (c.moveToNext())
          if (c.getString(1) != null && supported(c.getString(1)))
            rows.add(
                new Item(
                    DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)),
                    c.getString(1),
                    c.getLong(2)));
    }
    rows.sort((a, b) -> Long.compare(b.modified, a.modified));
    return rows;
  }

  void reload(Item chosen) {
    int task = ++revision;
    worker.execute(
        () -> {
          List<Item> rows = new ArrayList<>();
          String warning = "";
          try {
            rows = folderItems();
          } catch (Exception e) {
            warning = "Choose your model folder again.";
          }
          List<Item> result = rows;
          String problem = warning;
          ui(
              () -> {
                if (task != revision) return;
                folder.clear();
                folder.addAll(result);
                items.clear();
                for (Item row : folder) items.put(row.uri.toString(), row);
                try {
                  JSONArray rec = new JSONArray(prefs.getString("recent", "[]"));
                  for (int i = 0; i < rec.length(); i++) {
                    JSONObject r = rec.getJSONObject(i);
                    items.putIfAbsent(
                        r.getString("uri"),
                        new Item(Uri.parse(r.getString("uri")), r.getString("name"), 0));
                  }
                } catch (JSONException ignored) {
                }
                if (chosen != null) items.put(chosen.uri.toString(), chosen);
                drawItems();
                Item selected =
                    chosen != null
                        ? chosen
                        : items.isEmpty() ? null : items.values().iterator().next();
                if (selected != null) open(selected);
                else
                  message(
                      problem.isEmpty()
                          ? "Open a model or choose a folder of downloads."
                          : problem);
              });
        });
  }

  void remember(Item row) {
    try {
      JSONArray old = new JSONArray(prefs.getString("recent", "[]")),
          next =
              new JSONArray()
                  .put(new JSONObject().put("name", row.name).put("uri", row.uri.toString()));
      for (int i = 0; i < old.length() && next.length() < 20; i++)
        if (!old.getJSONObject(i).getString("uri").equals(row.uri.toString())) next.put(old.get(i));
      put("recent", next.toString());
    } catch (JSONException ignored) {
    }
  }

  void drawItems() {
    strip.removeAllViews();
    for (Item row : items.values()) {
      LinearLayout card = new LinearLayout(this);
      card.setOrientation(1);
      card.setPadding(dp(3), dp(4), dp(3), 0);
      card.setGravity(Gravity.CENTER);
      Bitmap bitmap = BitmapFactory.decodeFile(thumb(row).getPath());
      if (bitmap != null) {
        ImageView image = new ImageView(this);
        image.setImageBitmap(bitmap);
        card.addView(image, new LinearLayout.LayoutParams(dp(72), dp(44)));
      }
      TextView label = text(row.name, 13);
      label.setSingleLine(true);
      label.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
      card.addView(label, new LinearLayout.LayoutParams(dp(86), -2));
      card.setOnClickListener(
          v -> {
            if (!working && !sending) {
              if (current != null && current.uri.equals(row.uri) && mesh != null)
                js("selectCurrent()");
              else open(row);
            }
          });
      strip.addView(card);
    }
    gallery.post(this::nextThumbnail);
  }

  void nextThumbnail() {
    if (thumbnailBusy || working || sending || isDestroyed()) return;
    int left = gallery.getScrollX(), right = left + gallery.getWidth(), i = 0;
    for (Item row : items.values()) {
      View card = strip.getChildAt(i++);
      if (card == null || card.getRight() <= left || card.getLeft() >= right) continue;
      if (row == current
          || row.name.toLowerCase(Locale.ROOT).endsWith(".zip")
          || thumb(row).isFile()
          || !thumbnailAttempts.add(thumb(row).getName())) continue;
      thumbnailBusy = true;
      worker.execute(
          () -> {
            File
                input =
                    new File(
                        work,
                        id()
                            + (row.name.toLowerCase(Locale.ROOT).endsWith(".3mf")
                                ? ".3mf"
                                : ".stl")),
                out = new File(work, id() + ".stl");
            try {
              copy(getContentResolver().openInputStream(row.uri), input, 256L << 20);
              long h = engine();
              try {
                require(
                    h,
                    NativeEngineBridge.nativeExtractModelMeshToStl(
                        h, input.getPath(), out.getPath()));
              } finally {
                NativeEngineBridge.nativeDestroyEngine(h);
              }
              Thumbnails.render(out, thumb(row));
            } catch (Exception ignored) {
            } finally {
              input.delete();
              out.delete();
              ui(
                  () -> {
                    thumbnailBusy = false;
                    drawItems();
                  });
            }
          });
      return;
    }
  }

  static void copy(InputStream input, File target, long limit) throws IOException {
    if (input == null) throw new IOException("The file could not be opened.");
    try (InputStream in = input;
        OutputStream out = new BufferedOutputStream(new FileOutputStream(target))) {
      byte[] buf = new byte[65536];
      long total = 0;
      for (int n; (n = in.read(buf)) != -1; ) {
        total += n;
        if (total > limit) throw new IOException("This model is too large for CD.");
        out.write(buf, 0, n);
      }
    }
  }

  void open(Item row) {
    if (!supported(row.name)) {
      message("Choose an STL, 3MF, or ZIP model.");
      return;
    }
    int task = ++revision;
    current = row;
    working = true;
    prepared = false;
    layerReady = false;

    setLayerMode(false);

    mesh = null;
    meshId = "";
    supports = "Off";
    resizeButton.setVisibility(View.GONE);
    gcode = null;
    title.setText(row.name);
    detail.setText("");
    layer.setVisibility(View.GONE);
    message("Opening model…");
    js("showModel('')");
    refresh();
    worker.execute(
        () -> {
          try {
            String ext = row.name.substring(row.name.lastIndexOf('.')).toLowerCase(Locale.ROOT);
            File input = new File(work, id() + ext);
            File retained =
                new File(
                    getFilesDir(),
                    "shared-"
                        + UUID.nameUUIDFromBytes(
                            row.uri.toString().getBytes(StandardCharsets.UTF_8))
                        + ext);
            try {
              copy(getContentResolver().openInputStream(row.uri), input, 256L << 20);
              if (row.modified == 0
                  && getContentResolver().getPersistedUriPermissions().stream()
                      .noneMatch(g -> g.getUri().equals(row.uri))) {
                File tmp = new File(getFilesDir(), retained.getName() + ".tmp");
                Files.copy(
                    input.toPath(),
                    tmp.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                Files.move(
                    tmp.toPath(),
                    retained.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
              }
            } catch (SecurityException | FileNotFoundException unavailable) {
              if (!retained.isFile()) throw new IOException("Reopen this model from Downloads.");
              Files.copy(
                  retained.toPath(),
                  input.toPath(),
                  java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            if (ext.equals(".zip")) {
              List<String> choices = new ArrayList<>();
              try (ZipFile zip = new ZipFile(input)) {
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                  ZipEntry entry = entries.nextElement();
                  String n = entry.getName().toLowerCase(Locale.ROOT);
                  if (!entry.isDirectory()
                      && (n.endsWith(".stl") || n.endsWith(".3mf"))
                      && !n.startsWith("__macosx/")) choices.add(entry.getName());
                }
              }
              if (choices.isEmpty()) throw new IOException("No STL or 3MF model in this ZIP.");
              if (choices.size() > 1) {
                ui(
                    () -> {
                      if (task != revision) return;
                      new AlertDialog.Builder(this)
                          .setTitle("Choose a part")
                          .setItems(
                              choices.toArray(new String[0]),
                              (d, index) ->
                                  worker.execute(() -> part(row, input, choices.get(index), task)))
                          .setOnCancelListener(d -> fail(task, "Choose a file to preview."))
                          .show();
                    });
                return;
              }
              part(row, input, choices.get(0), task);
            } else convert(row, input, row.name, task);
          } catch (Exception e) {
            fail(task, error(e));
          }
        });
  }

  void part(Item row, File archive, String name, int task) {
    try (ZipFile zip = new ZipFile(archive)) {
      File f =
          new File(work, id() + (name.toLowerCase(Locale.ROOT).endsWith(".stl") ? ".stl" : ".3mf"));
      copy(zip.getInputStream(zip.getEntry(name)), f, 256L << 20);
      convert(row, f, name, task);
    } catch (Exception e) {
      fail(task, error(e));
    }
  }

  long engine() throws Exception {
    File resources = new File(work, "resources"), info = new File(resources, "info");
    info.mkdirs();
    new File(resources, "profiles").mkdirs();
    for (String name : getAssets().list("info")) {
      File f = new File(info, name);
      if (!f.exists()) copy(getAssets().open("info/" + name), f, 16L << 20);
    }
    NativeEngineBridge.nativeConfigureRuntimePaths(resources.getPath(), work.getPath());
    long h = NativeEngineBridge.nativeCreateEngine();
    if (h == 0) throw new IOException("Could not start the slicing engine.");
    return h;
  }

  void require(long h, boolean ok) throws IOException {
    if (!ok) throw new IOException(NativeEngineBridge.nativeGetLastError(h));
  }

  void convert(Item row, File input, String name, int task) throws Exception {
    String token = id();
    File output = new File(work, token + ".stl");
    long h = engine();
    try {
      require(
          h, NativeEngineBridge.nativeExtractModelMeshToStl(h, input.getPath(), output.getPath()));
    } finally {
      NativeEngineBridge.nativeDestroyEngine(h);
      input.delete();
    }
    Mesh geometry = new Mesh(output);
    ui(
        () -> {
          if (task != revision) return;
          originalId = token;
          originalMesh = geometry;
          mesh = geometry;
          meshId = token;
          working = false;
          title.setText(name);
          detail.setText(mesh.label());
          message(
              geometry.fits()
                  ? settings()
                  : "Model exceeds the 220 mm build volume or has zero thickness.");
          remember(row);
          js("showModel(" + JSONObject.quote(token) + ")");
          refresh();
        });
  }

  void fail(int task, String s) {
    ui(
        () -> {
          if (task != revision) return;
          working = false;
          message(s);
          refresh();
        });
  }

  void primary() {
    if (!saved("pending").isEmpty()) {
      inspect(true);
      return;
    }
    if (!prepared) {
      prepare();
      return;
    }
    if (saved("host").isEmpty()) {
      findPrinter();
      return;
    }
    send();
  }

  void resize() {
    if (working || sending || mesh == null) return;
    LinearLayout box = form();
    Spinner axis =
        spinner(
            box, "Dimension", new String[] {"Width (X)", "Depth (Y)", "Height (Z)"}, "Width (X)");
    EditText size = field(box, "Size in millimeters", "");
    size.setInputType(
        android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
    axis.setOnItemSelectedListener(
        new AdapterView.OnItemSelectedListener() {
          public void onNothingSelected(AdapterView<?> parent) {}

          public void onItemSelected(AdapterView<?> parent, View v, int i, long id) {
            size.setText(String.format(Locale.US, "%.3f", mesh.size[i]));
            size.selectAll();
          }
        });
    box.addView(text("All three dimensions scale together.", 15));
    AlertDialog d =
        new AlertDialog.Builder(this)
            .setTitle("Resize in millimeters")
            .setView(box)
            .setNegativeButton("Close", null)
            .setPositiveButton("Apply", null)
            .create();
    d.show();
    d.getButton(-1)
        .setOnClickListener(
            v -> {
              int i = axis.getSelectedItemPosition();
              double mm;
              try {
                mm = Double.parseDouble(size.getText().toString().trim().replace(',', '.'));
              } catch (NumberFormatException e) {
                mm = 0;
              }
              double factor = mm / originalMesh.size[i];
              if (!(factor > 0)
                  || !Double.isFinite(factor)
                  || Arrays.stream(originalMesh.size).max().orElse(0) * factor > 220.001) {
                size.setError("Choose a size that fits the 220 mm build volume.");
                return;
              }
              d.dismiss();
              int task = ++revision;
              String token = id();
              File original = new File(work, originalId + ".stl");
              working = true;
              refresh();
              worker.execute(
                  () -> {
                    try {
                      Mesh next = Mesh.resized(original, new File(work, token + ".stl"), factor);
                      ui(
                          () -> {
                            if (task != revision) return;
                            mesh = next;
                            meshId = token;
                            working = false;
                            prepared = false;
                            layerReady = false;
                            gcode = null;
                            setLayerMode(false);
                            detail.setText(mesh.label());
                            message(settings());
                            js("showModel(" + JSONObject.quote(token) + ",true)");
                            refresh();
                          });
                    } catch (Exception e) {
                      fail(task, error(e));
                    }
                  });
            });
  }

  void setup() {
    setup(false);
  }

  void setup(boolean prepareAfter) {
    if (working || sending) return;
    LinearLayout box = form();
    Spinner nozzle =
        spinner(
            box,
            "Installed nozzle (mm)",
            new String[] {"0.25", "0.4", "0.6", "0.8"},
            prefs.getString("nozzle", "0.4"));
    Spinner material =
        spinner(
            box,
            "Loaded filament",
            new String[] {"PLA", "PLA+", "PETG", "ASA"},
            prefs.getString("material", "PLA"));
    Spinner support =
        spinner(box, "Automatic supports", new String[] {"Off", "Normal", "Tree"}, supports);
    new AlertDialog.Builder(this)
        .setTitle("Print setup")
        .setView(box)
        .setNegativeButton("Close", null)
        .setPositiveButton(
            "Use settings",
            (d, w) -> {
              supports = support.getSelectedItem().toString();
              resizeButton.setVisibility(View.GONE);
              put("nozzle", nozzle.getSelectedItem().toString());
              put("material", material.getSelectedItem().toString());
              prepared = false;
              gcode = null;

              layerReady = false;

              setLayerMode(false);

              js("showModel(" + JSONObject.quote(meshId) + ")");
              message(settings());
              refresh();
              if (prepareAfter) prepare();
            })
        .show();
  }

  String settings() {
    return prefs.getString("nozzle", "0.4") + " mm · " + prefs.getString("material", "PLA");
  }

  LinearLayout form() {
    LinearLayout l = new LinearLayout(this);
    l.setOrientation(1);
    l.setPadding(dp(20), dp(8), dp(20), 0);
    return l;
  }

  Spinner spinner(LinearLayout l, String prompt, String[] values, String selected) {
    l.addView(text(prompt, 15));
    Spinner s = new Spinner(this);
    s.setAdapter(
        new ArrayAdapter<String>(this, android.R.layout.simple_spinner_dropdown_item, values));
    s.setSelection(Arrays.asList(values).indexOf(selected));
    l.addView(s);
    return s;
  }

  void prepare() {
    if (mesh == null || !mesh.fits()) return;
    if (saved("nozzle").isEmpty()) {
      setup(true);
      return;
    }
    working = true;
    String token = meshId;
    int task = revision;
    String chosenSupports = supports;
    String profile = saved("nozzle") + "/" + saved("material");
    message("Preparing layers on your phone…");
    refresh();
    worker.execute(
        () -> {
          try {
            String config;
            try (InputStream in = getAssets().open("profiles.json")) {
              config =
                  new JSONObject(new String(read(in), StandardCharsets.UTF_8))
                      .getJSONObject(profile)
                      .toString();
            }
            File result = new File(work, token + ".gcode");
            long h = engine();
            String timing;
            try {
              require(
                  h,
                  NativeEngineBridge.nativeLoadModel(h, new File(work, token + ".stl").getPath()));
              JSONObject options = new JSONObject(config);
              options.put("enable_support", !chosenSupports.equals("Off"));
              if (!chosenSupports.equals("Off"))
                options.put(
                    "support_type", chosenSupports.equals("Tree") ? "tree(auto)" : "normal(auto)");
              require(h, NativeEngineBridge.nativeSetConfigJson(h, options.toString()));
              byte[] picture = Thumbnails.forPrinter(new File(work, token + ".stl"), 140, 110);
              require(
                  h,
                  NativeEngineBridge.nativeAddSliceThumbnailRgba(
                      h, 140, 110, "PNG", "gcode", picture));
              require(h, NativeEngineBridge.nativeSlice(h));
              timing = NativeEngineBridge.nativeGetGcodeSummary(h);
              require(h, NativeEngineBridge.nativeWriteGcodeToFile(h, result.getPath()));
            } finally {
              NativeEngineBridge.nativeDestroyEngine(h);
            }
            String summary = Layers.extract(result, new File(work, token + ".layers"), timing);
            ui(
                () -> {
                  if (task != revision) return;
                  estimate = summary;
                  working = false;
                  prepared = true;
                  gcode = result;
                  message(settings() + " · " + summary);
                  js("showLayers(" + JSONObject.quote(token) + ")");
                  refresh();
                });
          } catch (Exception e) {
            fail(task, error(e));
          }
        });
  }

  static byte[] read(InputStream in) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    byte[] b = new byte[8192];
    for (int n; (n = in.read(b)) != -1; ) out.write(b, 0, n);
    return out.toByteArray();
  }

  EditText field(LinearLayout l, String hint, String value) {
    EditText input = new EditText(this);
    input.setSingleLine();
    input.setHint(hint);
    input.setText(value);
    l.addView(input);
    return input;
  }

  void findPrinter() {
    if (sending) return;
    LinearLayout box = form();
    TextView status = text("Searching your Wi-Fi for a 5M Pro…", 16);
    box.addView(status);
    AlertDialog search =
        new AlertDialog.Builder(this)
            .setTitle("Printers on Wi-Fi")
            .setView(box)
            .setNeutralButton("Enter manually", (d, w) -> pairDialog(null, null))
            .setNegativeButton("Close", null)
            .setPositiveButton("Search again", null)
            .create();
    search.show();
    Button retry = search.getButton(-1);
    retry.setVisibility(View.GONE);
    retry.setOnClickListener(
        v -> {
          search.dismiss();
          findPrinter();
        });
    network.execute(
        () -> {
          try {
            Map<String, String> printers = Printer.discover(this);
            ui(
                () -> {
                  if (!search.isShowing()) return;
                  retry.setVisibility(View.VISIBLE);
                  if (printers.isEmpty()) {
                    status.setText(
                        "No 5M Pro found. Once the printer has restarted, check that both devices"
                            + " are on the same Wi-Fi and search again.");
                    return;
                  }
                  status.setText("Choose your printer.");
                  for (Map.Entry<String, String> entry : printers.entrySet()) {
                    box.addView(
                        button(
                            "Adventurer 5M Pro · " + entry.getKey(),
                            () -> {
                              search.dismiss();
                              pairDialog(entry.getKey(), entry.getValue());
                            }));
                  }
                });
          } catch (Exception e) {
            ui(
                () -> {
                  if (search.isShowing()) {
                    status.setText(error(e));
                    retry.setVisibility(View.VISIBLE);
                  }
                });
          }
        });
  }

  void pairDialog(String foundHost, String foundSerial) {
    if (sending) return;
    LinearLayout box = form();
    box.addView(text("Use LAN-only mode on the printer. Enter its access code.", 15));
    EditText
        host = field(box, "Printer Wi-Fi address", foundHost == null ? saved("host") : foundHost),
        serial =
            field(
                box, "Printer serial number", foundSerial == null ? saved("serial") : foundSerial);
    boolean discovered = foundHost != null;
    if (discovered) {
      host.setVisibility(View.GONE);
      serial.setVisibility(View.GONE);
    }
    EditText code =
        field(
            box,
            "Access code",
            (discovered && !foundSerial.equals(saved("serial"))) ? "" : saved("code"));
    code.setInputType(129);
    AlertDialog dialog =
        new AlertDialog.Builder(this)
            .setTitle("Adventurer 5M Pro")
            .setView(box)
            .setNeutralButton("Search Wi-Fi", (d, w) -> findPrinter())
            .setNegativeButton("Close", null)
            .setPositiveButton("Connect", null)
            .create();
    dialog.show();
    dialog
        .getButton(-1)
        .setOnClickListener(
            v -> {
              String a = host.getText().toString(),
                  b = serial.getText().toString(),
                  c = code.getText().toString();
              if (!saved("pending").isEmpty() && !b.equals(saved("serial"))) {
                code.setError("Resolve the pending job on the paired printer first.");
                return;
              }
              dialog.getButton(-1).setEnabled(false);
              network.execute(
                  () -> {
                    try {
                      Printer p = new Printer(this, a, b, c);
                      p.request("/checkCode", new JSONObject());
                      p.status();
                      ui(
                          () -> {
                            prefs
                                .edit()
                                .putString("host", p.host)
                                .putString("serial", p.serial)
                                .putString("code", p.code)
                                .apply();
                            dialog.dismiss();
                            inspect(false);
                          });
                    } catch (Exception e) {
                      ui(
                          () -> {
                            dialog.getButton(-1).setEnabled(true);
                            code.setError(error(e));
                          });
                    }
                  });
            });
  }

  Printer printer() throws IOException {
    return new Printer(this, saved("host"), saved("serial"), saved("code"));
  }

  void send() {
    if (!prepared || gcode == null || sending || working) return;
    final File file = gcode;
    final String job = "CD-" + meshId + ".gcode";
    sending = true;
    refresh();
    network.execute(
        () -> {
          try {
            Printer p = printer();
            if (!Printer.idle(p.status())) throw new IOException("The printer is occupied.");
            if (!prefs.edit().putString("pending", job).commit())
              throw new IOException("Could not record the pending transfer.");
            p.send(file, job);
            ui(() -> message("Job sent. Waiting for the printer to confirm."));
          } catch (Exception e) {
            ui(() -> message(error(e)));
          } finally {
            ui(
                () -> {
                  sending = false;
                  refresh();
                  inspect(false);
                });
          }
        });
  }

  void inspect(boolean explicit) {
    if (polling || sending || saved("host").isEmpty()) return;
    polling = true;
    network.execute(
        () -> {
          try {
            JSONObject data = printer().status();
            ui(
                () -> {
                  String state = data.optString("status", "connected"),
                      job = saved("pending"),
                      name = new File(data.optString("printFileName")).getName();
                  networkState = state;
                  if (!job.isEmpty()
                      && job.equals(name)
                      && ("printing".equalsIgnoreCase(state)
                          || "completed".equalsIgnoreCase(state))) {
                    put("pending", "");
                    prepared = false;
                    message("Printer confirmed: " + state + " · " + name);
                  } else if (explicit && !job.isEmpty() && Printer.idle(data)) {
                    new AlertDialog.Builder(this)
                        .setTitle("Printer reports " + state)
                        .setMessage(
                            "Check the printer screen for "
                                + job
                                + ". Clear the pending transfer only after verifying its state.")
                        .setNegativeButton("Keep waiting", null)
                        .setPositiveButton(
                            "Clear pending transfer",
                            (d, w) -> {
                              put("pending", "");
                              message("Pending transfer cleared.");
                              refresh();
                            })
                        .show();
                  } else if (explicit || !job.isEmpty())
                    message("Printer: " + state + (name.isEmpty() ? "" : " · " + name));
                  refresh();
                });
          } catch (Exception e) {
            ui(
                () -> {
                  networkState = "Offline";
                  if (explicit) message(error(e));
                  refresh();
                });
          } finally {
            ui(() -> polling = false);
          }
        });
  }

  final Runnable poll =
      new Runnable() {
        public void run() {
          inspect(false);
          handler.postDelayed(this, 6000);
        }
      };

  @Override
  protected void onResume() {
    super.onResume();
    handler.post(poll);
  }

  @Override
  protected void onPause() {
    handler.removeCallbacks(poll);
    super.onPause();
  }

  @Override
  protected void onDestroy() {
    worker.shutdown();
    network.shutdown();
    root.removeView(view);
    view.destroy();
    super.onDestroy();
  }
}
