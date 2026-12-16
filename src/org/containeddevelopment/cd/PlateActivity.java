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
  ScrollView gallery;
  LinearLayout toolsRow, files, nav;
  TextView summary, historyTitle;
  Button orb, exit, flat;
  String stage = "History", projectKey = "";
  boolean selected, picking, openPreview;
  String walls = "", infill = "", height = "", brim = "";
  boolean thumbnailBusy, layerReady;
  final int ink = 0xff262922, paper = 0xfff4f1ea, orange = 0xfff18b43;
  SharedPreferences prefs;
  LinearLayout root, strip;
  WebView view;
  TextView title, detail, note;
  Button action, printerButton;
  SeekBar layer;

  View devicesSpace;
  CameraView cameraView;
  String currentJob = "";
  boolean cancelBusy;

  TextView layerNumber;

  boolean showingLayers;

  Item current;
  Mesh mesh;
  File work, gcode;
  Button resizeButton;
  PopupWindow configuration;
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
    orb = button("History", this::setup);
    android.graphics.drawable.GradientDrawable circle =
        new android.graphics.drawable.GradientDrawable();
    circle.setShape(android.graphics.drawable.GradientDrawable.OVAL);
    circle.setColor(0xfff7a75f);
    orb.setBackground(circle);
    orb.setPadding(0, 0, 0, 0);
    orb.setTextSize(12);
    orb.setElevation(dp(6));
    header.addView(orb, new LinearLayout.LayoutParams(dp(62), dp(62)));
    header.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
    exit = button("History", this::leave);
    header.addView(exit);
    historyTitle = text("Project history", 24);
    root.addView(historyTitle);
    printerButton = button("Adventurer 5M Pro · " + networkState, this::deviceMenu);
    try (InputStream image = getAssets().open("adventurer-5m-pro.png")) {
      android.graphics.drawable.BitmapDrawable photo = new android.graphics.drawable.BitmapDrawable(getResources(), BitmapFactory.decodeStream(image));
      photo.setBounds(0, 0, dp(140), dp(140));
      printerButton.setCompoundDrawables(null, photo, null, null);
    } catch (IOException ignored) {}
    root.addView(printerButton);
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
    toolsRow = new LinearLayout(this);
    root.addView(toolsRow);
    toolsRow.addView(resizeButton);
    toolsRow.addView(button("Rotate", this::rotate));
    flat = button("Lay flat", () -> faceMode(!picking));
    toolsRow.addView(flat);
    resizeButton.setVisibility(View.GONE);
    gallery = new ScrollView(this);
    strip = new LinearLayout(this);
    strip.setOrientation(1);
    gallery.addView(strip);
    root.addView(gallery, new LinearLayout.LayoutParams(-1, 0, 1));
    gallery.setOnScrollChangeListener((v, x, y, oldX, oldY) -> nextThumbnail());
    files = new LinearLayout(this);
    root.addView(files);
    files.addView(button("Open file", () -> pick(false)));
    files.addView(button("Model folder", () -> pick(true)));
    summary = text("", 16);
    root.addView(summary);
    note = text("", 15);
    root.addView(note);
    action = button("Prepare print", this::primary);
    action.setBackgroundTintList(ColorStateList.valueOf(orange));
    root.addView(action);
    devicesSpace = new Space(this);
    root.addView(devicesSpace, new LinearLayout.LayoutParams(1, 0, 1));
    nav = new LinearLayout(this);
    root.addView(nav);
    for (String tab : new String[] {"Prepare", "Preview", "Devices"})
      nav.addView(button(tab, () -> navigate(tab)), new LinearLayout.LayoutParams(0, -2, 1));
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

  void leave() {
    if (stage.equals("History")) {
      finish();
      return;
    }
    navigate("History");
  }

  @Override
  public void onBackPressed() {
    if (picking) {
      faceMode(false);
      return;
    }
    if (stage.equals("Preview")) navigate("Prepare");
    else leave();
  }

  void navigate(String next) {
    if (picking) faceMode(false);
    if (next.equals("Preview") && mesh == null && !working) {
      stage = "History";
      message("Open a project to prepare its preview.");
      refresh();
      return;
    }
    stage = next;
    openPreview = false;
    if (next.equals("History")) {
      drawItems();
      message(items.isEmpty() ? "Open a model to start a project." : "");
    }
    if (stage.equals("Preview") && mesh != null && !prepared && !working) {
      openPreview = true;
      prepare();
    }
    setLayerMode(stage.equals("Preview") && layerReady);
    if (stage.equals("Devices")) inspect(false);
    refresh();
  }

  void faceMode(boolean on) {
    picking = on;
    flat.setText(on ? "Cancel" : "Lay flat");
    js("pickFace(" + on + ")");
    message(on ? "Tap the outside face to place on the plate." : settings());
  }

  void rotate() {
    if (working || sending || mesh == null) return;
    LinearLayout box = form();
    Spinner axis = spinner(box, "Rotate around axis", new String[] {"X", "Y", "Z"}, "X");
    EditText degrees = field(box, "Degrees", "90");
    degrees.selectAll();
    degrees.setInputType(8194 | 4096);
    AlertDialog d =
        new AlertDialog.Builder(this)
            .setTitle("Rotate part")
            .setView(box)
            .setNegativeButton("Close", null)
            .setPositiveButton("Apply", null)
            .create();
    d.show();
    d.getButton(-1)
        .setOnClickListener(
            v -> {
              try {
                double a =
                    Double.parseDouble(degrees.getText().toString().trim().replace(',', '.'));
                if (!Double.isFinite(a)) throw new NumberFormatException();
                int i = axis.getSelectedItemPosition();
                d.dismiss();
                transform(
                    1, i == 0 ? 1 : 0, i == 1 ? 1 : 0, i == 2 ? 1 : 0, Math.toRadians(a % 360));
              } catch (NumberFormatException e) {
                degrees.setError("Enter an angle in degrees.");
              }
            });
  }

  void transform(double scale, double x, double y, double z, double angle) {
    if (mesh == null || working || sending) return;
    int task = ++revision;
    String token = id();
    File source = new File(work, meshId + ".stl"), out = new File(work, token + ".stl");
    String key = projectKey;
    working = true;
    refresh();
    worker.execute(
        () -> {
          try {
            Mesh next = Mesh.transformed(source, out, scale, x, y, z, angle);
            File durable = new File(getFilesDir(), key + ".stl"),
                tmp = new File(getFilesDir(), token + ".tmp");
            Files.copy(out.toPath(), tmp.toPath());
            Files.move(
                tmp.toPath(),
                durable.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            ui(
                () -> {
                  if (task != revision) return;
                  mesh = next;
                  meshId = token;
                  working = false;
                  prepared = false;
                  layerReady = false;
                  gcode = null;
                  estimate = "";
                  selected = true;
                  setLayerMode(false);
                  detail.setText(mesh.axes());
                  message(next.fits() ? settings() : "Part exceeds the build volume.");
                  js("showModel(" + JSONObject.quote(token) + ",true)");
                  refresh();
                });
          } catch (Exception e) {
            fail(task, error(e));
          }
        });
  }

  void setLayerMode(boolean on) {

    showingLayers = on;

    layer.setVisibility(on ? View.VISIBLE : View.GONE);

    layerNumber.setVisibility(on ? View.VISIBLE : View.GONE);

    layerNumber.setText("Layers 1–" + (layer.getProgress() + 1) + " of " + (layer.getMax() + 1));

    js("showLayerMode(" + on + ")");
  }

  public final class Display {

    @JavascriptInterface
    public void flatFace(String token, double nx, double ny, double nz) {
      ui(
          () -> {
            if (!picking || !token.equals(meshId)) return;
            faceMode(false);
            double length = Math.hypot(nx, ny);
            transform(
                1,
                length > 1e-8 ? -ny / length : 1,
                length > 1e-8 ? nx / length : 0,
                0,
                Math.acos(Math.max(-1, Math.min(1, -nz))));
          });
    }

    @JavascriptInterface
    public void selection(String token, boolean selected) {

      ui(
          () -> {
            if (mesh != null && meshId.equals(token)) {
              detail.setText(selected ? "Selected · " + mesh.axes() : mesh.label());
              PlateActivity.this.selected = selected;
              refresh();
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

              if (openPreview && stage.equals("Prepare")) stage = "Preview";
              openPreview = false;
              setLayerMode(stage.equals("Preview"));
              refresh();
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
    boolean history = stage.equals("History"),
        devices = stage.equals("Devices"),
        edit = stage.equals("Prepare"),
        preview = stage.equals("Preview");
    boolean plate = edit || preview;
    orb.setText(stage);
    exit.setText(history ? "Exit" : "History");
    historyTitle.setVisibility(history || devices ? View.VISIBLE : View.GONE);
    historyTitle.setText(devices ? "Devices" : "Project history");
    printerButton.setVisibility(devices ? View.VISIBLE : View.GONE);
    view.setVisibility(plate ? View.VISIBLE : View.GONE);
    title.setVisibility(plate ? View.VISIBLE : View.GONE);
    detail.setVisibility(plate ? View.VISIBLE : View.GONE);
    files.setVisibility(history || (edit && mesh == null && !working) ? View.VISIBLE : View.GONE);
    gallery.setVisibility(history ? View.VISIBLE : View.GONE);
    toolsRow.setVisibility(edit && selected && mesh != null && !working ? View.VISIBLE : View.GONE);
    resizeButton.setVisibility(View.VISIBLE);
    devicesSpace.setVisibility(devices ? View.VISIBLE : View.GONE);
    layer.setVisibility(preview && layerReady ? View.VISIBLE : View.GONE);
    layerNumber.setVisibility(layer.getVisibility());
    summary.setText(estimate);
    summary.setVisibility(plate && prepared && !estimate.isEmpty() ? View.VISIBLE : View.GONE);
    action.setVisibility(
        plate && mesh != null || devices && !saved("pending").isEmpty() ? View.VISIBLE : View.GONE);
    for (int i = 0; i < nav.getChildCount(); i++) {
      Button tab = (Button) nav.getChildAt(i);
      tab.setTextColor(tab.getText().equals(stage) ? 0xff006c64 : ink);
    }
    boolean pending = !saved("pending").isEmpty();
    action.setText(
        sending
            ? "Sending…"
            : pending
                ? "Check print status"
                : working
                    ? "Preparing…"
                    : prepared ? (edit ? "View preview" : "Print") : "Prepare print");
    action.setEnabled(
        !working
            && !sending
            && (pending || mesh != null && mesh.fits() && (!prepared || layerReady)));
    printerButton.setText(
        "Adventurer 5M Pro · "
            + (networkState.equalsIgnoreCase("cancel") ? "Job canceled" : networkState)
            + (saved("serial").isEmpty() ? "" : "\n" + saved("serial")));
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
                for (Item row : folder) items.put(row.uri.toString(), row);
                if (chosen != null) items.put(chosen.uri.toString(), chosen);
                drawItems();
                if (chosen != null) open(chosen);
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
      card.setOrientation(0);
      card.setPadding(dp(3), dp(4), dp(3), 0);
      card.setGravity(Gravity.CENTER_VERTICAL);
      card.setMinimumHeight(dp(58));
      Bitmap bitmap = BitmapFactory.decodeFile(thumb(row).getPath());
      if (bitmap != null) {
        ImageView image = new ImageView(this);
        image.setImageBitmap(bitmap);
        card.addView(image, new LinearLayout.LayoutParams(dp(72), dp(44)));
      }
      TextView label = text(row.name, 13);
      label.setSingleLine(true);
      label.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
      card.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
      card.setOnClickListener(
          v -> {
            if (!working && !sending) {
              if (current != null && current.uri.equals(row.uri) && mesh != null)
                navigate("Prepare");
              else open(row);
            }
          });
      strip.addView(card);
    }
    if (stage.equals("History")) gallery.post(this::nextThumbnail);
  }

  void nextThumbnail() {
    if (!stage.equals("History") || thumbnailBusy || working || sending || isDestroyed()) return;
    int left = gallery.getScrollY(), right = left + gallery.getHeight(), i = 0;
    for (Item row : items.values()) {
      View card = strip.getChildAt(i++);
      if (card == null || card.getBottom() <= left || card.getTop() >= right) continue;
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
    stage = "Prepare";
    selected = false;
    estimate = "";
    picking = false;
    openPreview = false;
    flat.setText("Lay flat");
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
    java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
    digest.update((row.uri + "|" + name + "|").getBytes(StandardCharsets.UTF_8));
    try (InputStream original = new BufferedInputStream(new FileInputStream(output))) {
      byte[] chunk = new byte[65536];
      int count;
      while ((count = original.read(chunk)) != -1) digest.update(chunk, 0, count);
    }
    String key = "project-" + UUID.nameUUIDFromBytes(digest.digest());
    File durable = new File(getFilesDir(), key + ".stl");
    if (durable.exists())
      Files.copy(
          durable.toPath(), output.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    Mesh geometry = new Mesh(output);
    ui(
        () -> {
          if (task != revision) return;
          projectKey = key;
          walls = option(key, "walls");
          infill = option(key, "infill");
          height = option(key, "height");
          brim = option(key, "brim");
          supports = prefs.getString(key + "supports", prefs.getString("default-supports", "Off"));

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
      openPreview = true;
      prepare();
      return;
    }
    if (stage.equals("Prepare")) {
      navigate("Preview");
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
              double factor = mm / mesh.size[i];
              if (!(factor > 0)
                  || !Double.isFinite(factor)
                  || Arrays.stream(mesh.size).max().orElse(0) * factor > 220.001) {
                size.setError("Choose a size that fits the 220 mm build volume.");
                return;
              }
              d.dismiss();
              transform(factor, 1, 0, 0, 0);
            });
  }

  void setup() {
    setup(false);
  }

  String option(String key, String field) {
    return prefs.getString(key + field, prefs.getString("default-" + field, ""));
  }

  EditText settingField(LinearLayout box, String label, String value, boolean integer) {
    box.addView(text(label, 15));
    EditText input = field(box, "Profile default", value);
    input.setInputType(integer ? 2 : 8194);
    return input;
  }

  String numeric(EditText input, double min, double max, boolean integer) {
    String value = input.getText().toString().trim().replace(',', '.');
    if (value.isEmpty()) return value;
    try {
      double n = Double.parseDouble(value);
      if (Double.isFinite(n) && n >= min && n <= max && (!integer || n == Math.rint(n)))
        return value;
    } catch (NumberFormatException ignored) {
    }
    input.setError("Enter a value from " + min + " to " + max);
    input.requestFocus();
    return null;
  }

  void setup(boolean prepareAfter) {
    if (working || sending) return;
    if (configuration != null && configuration.isShowing()) {
      configuration.dismiss();
      return;
    }
    JSONObject profiles;
    try (InputStream in = getAssets().open("profiles.json")) {
      profiles = new JSONObject(new String(read(in), StandardCharsets.UTF_8));
    } catch (Exception e) {
      message(error(e));
      return;
    }
    String key = mesh == null ? "default-" : projectKey;
    LinearLayout box = form();
    box.addView(text("Print configuration", 22));
    box.addView(text(mesh == null ? "Defaults for new projects" : title.getText().toString(), 14));
    Spinner nozzle =
        spinner(
            box,
            "Nozzle diameter (mm)",
            new String[] {"0.25", "0.4", "0.6", "0.8"},
            prefs.getString("nozzle", "0.4"));
    Spinner material =
        spinner(
            box,
            "Filament",
            new String[] {"PLA", "PLA+", "PETG", "ASA"},
            prefs.getString("material", "PLA"));
    EditText wallBox = settingField(box, "Wall count", option(key, "walls"), true);
    EditText infillBox = settingField(box, "Infill (%)", option(key, "infill"), false);
    EditText heightBox = settingField(box, "Layer height (mm)", option(key, "height"), false);
    EditText brimBox = settingField(box, "Outer brim width (mm)", option(key, "brim"), false);
    Spinner support =
        spinner(
            box,
            "Automatic supports",
            new String[] {"Off", "Normal", "Tree"},
            prefs.getString(key + "supports", prefs.getString("default-supports", "Off")));
    AdapterView.OnItemSelectedListener hints =
        new AdapterView.OnItemSelectedListener() {
          public void onNothingSelected(AdapterView<?> parent) {}

          public void onItemSelected(AdapterView<?> parent, View v, int i, long id) {
            JSONObject profile =
                profiles.optJSONObject(nozzle.getSelectedItem() + "/" + material.getSelectedItem());
            if (profile == null) return;
            wallBox.setHint("Profile: " + profile.optString("wall_loops"));
            infillBox.setHint("Profile: " + profile.optString("sparse_infill_density"));
            heightBox.setHint("Profile: " + profile.optString("layer_height") + " mm");
            brimBox.setHint("0 · Off");
          }
        };
    nozzle.setOnItemSelectedListener(hints);
    material.setOnItemSelectedListener(hints);
    LinearLayout buttons = new LinearLayout(this);
    box.addView(buttons);
    ScrollView scroll = new ScrollView(this);
    scroll.setFillViewport(false);
    scroll.addView(box);
    scroll.setBackgroundColor(paper);
    PopupWindow popup =
        new PopupWindow(
            scroll,
            root.getWidth() - dp(24),
            Math.max(
                dp(160),
                root.getHeight()
                    - root.getPaddingTop()
                    - root.getPaddingBottom()
                    - orb.getHeight()
                    - nav.getHeight()
                    - dp(10)),
            true);
    configuration = popup;
    popup.setFocusable(true);
    popup.setOutsideTouchable(true);
    popup.setElevation(dp(10));
    popup.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(paper));
    popup.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    buttons.addView(button("Close", popup::dismiss));
    buttons.addView(
        button(
            "Apply",
            () -> {
              JSONObject profile =
                  profiles.optJSONObject(
                      nozzle.getSelectedItem() + "/" + material.getSelectedItem());
              if (profile == null) return;
              String w = numeric(wallBox, 1, 100, true),
                  f = numeric(infillBox, 0, 100, false),
                  h =
                      numeric(
                          heightBox,
                          profile.optDouble("min_layer_height"),
                          profile.optDouble("max_layer_height"),
                          false),
                  b = numeric(brimBox, 0, 50, false);
              if (w == null || f == null || h == null || b == null) return;
              walls = w;
              infill = f;
              height = h;
              brim = b;
              supports = support.getSelectedItem().toString();
              put(key + "walls", w);
              put(key + "infill", f);
              put(key + "height", h);
              put(key + "brim", b);
              put(key + "supports", supports);
              put("nozzle", nozzle.getSelectedItem().toString());
              put("material", material.getSelectedItem().toString());
              prepared = false;
              layerReady = false;
              estimate = "";
              gcode = null;
              popup.dismiss();
              setLayerMode(false);
              if (stage.equals("Preview")) stage = "Prepare";
              message(settings());
              refresh();
              if (prepareAfter) {
                openPreview = true;
                prepare();
              }
            }));
    popup.showAsDropDown(orb, 0, dp(3));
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
    if (working || sending) return;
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
              if (!walls.isEmpty()) options.put("wall_loops", (int) Double.parseDouble(walls));
              if (!infill.isEmpty())
                options.put("sparse_infill_density", Double.parseDouble(infill));
              if (!height.isEmpty()) {
                double value = Double.parseDouble(height);
                if (value < options.getDouble("min_layer_height")
                    || value > options.getDouble("max_layer_height"))
                  throw new IOException(
                      "Choose a layer height for the installed nozzle in the configuration orb.");
                options.put("layer_height", value);
              }
              if (!brim.isEmpty()) {
                double width = Double.parseDouble(brim);
                options.put("brim_width", width);
                options.put("brim_type", width > 0 ? "outer_only" : "no_brim");
              }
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
            String summary =
                Layers.extract(
                    result,
                    new File(work, token + ".layers"),
                    timing,
                    !chosenSupports.equals("Off"));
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

  void deviceMenu() {
    if (saved("host").isEmpty()) {
      findPrinter();
      return;
    }
    final String job = currentJob;
    List<String> choices = new ArrayList<>(Arrays.asList("View live camera", "Configure connection", "Search Wi-Fi"));
    if (!cancelBusy && Printer.active(networkState)) choices.add("Cancel print");
    new AlertDialog.Builder(this).setTitle("Adventurer 5M Pro · " + networkState)
        .setItems(choices.toArray(new String[0]), (dialog, index) -> {
          if (index == 0) {
            cameraView = new CameraView(this);
            cameraView.open();
          } else if (index == 1) pairDialog(null, null);
          else if (index == 2) findPrinter();
          else confirmCancel(job);
        }).setNegativeButton("Close", null).show();
  }

  void confirmCancel(String job) {
    new AlertDialog.Builder(this).setTitle("Cancel this print?")
        .setMessage(job.isEmpty() ? "Stop the current job on your Adventurer 5M Pro?" : job)
        .setNegativeButton("Keep printing", null).setPositiveButton("Cancel print", (dialog, which) -> {
          if (cancelBusy) return;
          cancelBusy = true;
          network.execute(() -> {
            try {
              Printer p = printer();
              JSONObject latest = p.status();
              if (!Printer.active(latest.optString("status")) || !job.equals(new File(latest.optString("printFileName")).getName()))
                throw new IOException("The job has changed. Check the printer status.");
              p.control("jobCtl_cmd", new JSONObject().put("action", "cancel").put("jobID", ""));
              ui(() -> message("Cancel requested. Check the printer status for confirmation."));
            } catch (Exception e) {
              ui(() -> message(error(e)));
            } finally {
              ui(() -> { cancelBusy = false; inspect(false); });
            }
          });
        }).show();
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
                  currentJob = name;
                  if (!job.isEmpty()
                      && job.equals(name)
                      && ("printing".equalsIgnoreCase(state)
                          || "completed".equalsIgnoreCase(state))) {
                    put("pending", "");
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
    if (cameraView != null) cameraView.close();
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
