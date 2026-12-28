package io.eta.iconchanger;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class MainActivity extends Activity {
  private static final int PICK_ICON = 41;
  private static final int CROP_ICON = 42;
  private static final int ICON_SIZE = 512;
  private String selectedPkg = "";
  private String selectedLabel = "";
  private EditText activity;
  private TextView appInfo, status, rootStatus, hookStatus;
  private Uri pendingUri;

  private static final class AppEntry {
    final String label;
    final String pkg;
    final Drawable icon;
    AppEntry(String label, String pkg, Drawable icon) {
      this.label = label;
      this.pkg = pkg;
      this.icon = icon;
    }
  }

  @Override public void onCreate(Bundle b) {
    super.onCreate(b);
    LinearLayout root = new LinearLayout(this);
    root.setPadding(32,32,32,32);
    root.setOrientation(LinearLayout.VERTICAL);
    TextView title = new TextView(this);
    title.setText("ColorOS 图标工坊 · 1.4");
    title.setTextSize(22);
    root.addView(title);
    rootStatus = new TextView(this);
    rootStatus.setText("Root 权限：检测中…");
    rootStatus.setPadding(0, 8, 0, 8);
    root.addView(rootStatus);
    hookStatus = new TextView(this);
    hookStatus.setPadding(0, 0, 0, 8);
    root.addView(hookStatus);
    updateHookStatus();
    TextView hint = new TextView(this);
    hint.setText("选择应用和图片，保存后返回桌面。再次选择应用可查看图标处理进度。");
    root.addView(hint);
    Button chooseApp = new Button(this);
    chooseApp.setText("选择手机应用");
    root.addView(chooseApp);
    appInfo = new TextView(this);
    appInfo.setPadding(0, 16, 0, 16);
    appInfo.setText("尚未选择应用");
    root.addView(appInfo);
    chooseApp.setOnClickListener(v -> showAppPicker());
    activity = new EditText(this);
    activity.setHint("Activity（一般留空，仅高级用法）");
    root.addView(activity);
    Button pickButton = new Button(this);
    pickButton.setText("选择图标图片");
    root.addView(pickButton);
    pickButton.setOnClickListener(v -> {
      if (selectedPkg.isEmpty()) { status.setText("请先选择应用"); return; }
      Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
      i.setType("image/*");
      i.addCategory(Intent.CATEGORY_OPENABLE);
      startActivityForResult(i, PICK_ICON);
    });
    Button clearButton = new Button(this);
    clearButton.setText("清除该应用自定义图标");
    root.addView(clearButton);
    clearButton.setOnClickListener(v -> {
      if (selectedPkg.isEmpty()) { status.setText("请先选择应用"); return; }
      String p = selectedPkg;
      String k = key();
      SharedPreferences prefs = getSharedPreferences("eta_iconchanger", 0);
      SharedPreferences.Editor e = prefs.edit();
      long gen = prefs.getLong("generation", 0) + 1;
      if (!k.equals(p)) {
        e.remove(k).putLong("generation", gen).apply();
        notifyLauncher(this, p);
        status.setText("已清除单独设置的 Activity 图标，返回桌面后刷新。");
        return;
      }
      e.remove(p).remove("pending:" + p);
      e.putString("clear:" + p, String.valueOf(gen));
      e.putLong("generation", gen);
      e.apply();
      notifyLauncher(this, p);
      status.setText("正在清除并重启桌面…");
      new Thread(() -> {
        RootUtil.Result rootResult = RootUtil.checkRoot();
        if (rootResult.ok) {
          RootUtil.Result clear = RootUtil.clearIcon(p);
          if (clear.ok) {
            if (String.valueOf(gen).equals(prefs.getString("clear:" + p, null))) {
              prefs.edit().remove("clear:" + p).apply();
            }
            RootUtil.restartLauncher();
            runOnUiThread(() -> status.setText("已通过 Root 清除图标并重启桌面。"));
            return;
          }
        }
        notifyLauncher(MainActivity.this, p);
        runOnUiThread(() -> status.setText("Root 不可用；已交给 LSPosed 桌面进程处理，返回桌面后生效。"));
      }, "eta-root-clear").start();
    });
    status = new TextView(this);
    status.setPadding(0,24,0,0);
    root.addView(status);
    ScrollView scroll = new ScrollView(this);
    scroll.addView(root);
    setContentView(scroll);
    new Thread(() -> {
      RootUtil.Result r = RootUtil.checkRoot();
      runOnUiThread(() -> rootStatus.setText(r.ok ? "Root 权限：可用（更改图标后会自动重启桌面）" : "Root 权限：不可用，将回退到 LSPosed Hook"));
    }, "eta-root-check").start();
  }

  @Override protected void onResume() {
    super.onResume();
    updateHookStatus();
  }

  private void updateHookStatus() {
    if (hookStatus == null) return;
    SharedPreferences prefs = getSharedPreferences("eta_iconchanger", 0);
    long age = System.currentTimeMillis() - prefs.getLong("hook_ts14", 0);
    if (age < 0 || age > 10 * 60 * 1000L) {
      hookStatus.setText("未收到 1.4 的桌面回执。请确认 LSPosed 已勾选系统桌面（com.android.launcher），重启桌面后再查看。");
      return;
    }
    int flags = prefs.getInt("hook_flags14", 0);
    String summary = "桌面已加载 1.4 · 缓存" + ((flags & 1) != 0 ? "✓" : "×")
        + " 显示" + ((flags & 2) != 0 ? "✓" : "×") + " 动态主题" + ((flags & 4) != 0 ? "✓" : "×");
    if (!selectedPkg.isEmpty()) {
      String k = "hit14:" + selectedPkg;
      int stage = prefs.getLong(k, -1) == prefs.getLong("generation", 0) ? prefs.getInt(k + ":stage", 0) : 0;
      String detail = stage == 4 ? "已生成自定义显示图标" : stage == 3 ? "已生成自定义大图标"
          : stage == 2 ? "已替换加载结果，尚未收到显示回执" : stage == 1 ? "已找到配置，但图片读取失败"
          : prefs.contains(selectedPkg) || prefs.contains(key()) ? "已配置，尚未收到图标回执" : "未配置应用图标";
      summary += "\n" + selectedLabel + "：" + detail;
    }
    hookStatus.setText(summary);
  }

  private void showAppPicker() {
    new Thread(() -> {
      final List<AppEntry> apps = loadLaunchableApps();
      runOnUiThread(() -> {
        if (isFinishing()) return;
        if (apps.isEmpty()) { status.setText("没有检测到可启动的应用"); return; }
        showAppDialog(apps);
      });
    }, "eta-app-list").start();
  }

  private void showAppDialog(List<AppEntry> apps) {
    LinearLayout container = new LinearLayout(this);
    container.setOrientation(LinearLayout.VERTICAL);
    int pad = dp(16);
    container.setPadding(pad, dp(8), pad, 0);
    EditText search = new EditText(this);
    search.setHint("搜索应用名称或包名");
    search.setSingleLine(true);
    container.addView(search);
    ListView list = new ListView(this);
    container.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
    final List<AppEntry> filtered = new ArrayList<>(apps);
    final AppAdapter adapter = new AppAdapter(filtered);
    list.setAdapter(adapter);
    AlertDialog dialog = new AlertDialog.Builder(this)
        .setTitle("选择应用")
        .setView(container)
        .setNegativeButton("取消", null)
        .create();
    list.setOnItemClickListener((parent, view, position, id) -> {
      if (position < 0 || position >= filtered.size()) return;
      AppEntry entry = filtered.get(position);
      if (!entry.pkg.equals(selectedPkg)) activity.setText("");
      selectedLabel = entry.label;
      selectedPkg = entry.pkg;
      appInfo.setText("已选择：" + selectedLabel + "\n包名：" + selectedPkg);
      updateHookStatus();
      status.setText("");
      dialog.dismiss();
    });
    search.addTextChangedListener(new TextWatcher() {
      @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
      @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
      @Override public void afterTextChanged(Editable s) {
        String query = s == null ? "" : s.toString().trim().toLowerCase(Locale.getDefault());
        filtered.clear();
        for (AppEntry entry : apps) {
          if (query.isEmpty() || entry.label.toLowerCase(Locale.getDefault()).contains(query) || entry.pkg.toLowerCase(Locale.getDefault()).contains(query)) {
            filtered.add(entry);
          }
        }
        adapter.notifyDataSetChanged();
      }
    });
    dialog.show();
    if (dialog.getWindow() != null) {
      dialog.getWindow().setLayout(
          (int) (getResources().getDisplayMetrics().widthPixels * 0.92f),
          (int) (getResources().getDisplayMetrics().heightPixels * 0.68f));
    }
  }

  private final class AppAdapter extends BaseAdapter {
    private final List<AppEntry> items;
    AppAdapter(List<AppEntry> items) { this.items = items; }
    @Override public int getCount() { return items.size(); }
    @Override public Object getItem(int position) { return items.get(position); }
    @Override public long getItemId(int position) { return position; }
    @Override public View getView(int position, View convertView, ViewGroup parent) {
      AppEntry entry = items.get(position);
      LinearLayout row = new LinearLayout(MainActivity.this);
      row.setOrientation(LinearLayout.HORIZONTAL);
      row.setGravity(Gravity.CENTER_VERTICAL);
      row.setPadding(dp(8), dp(10), dp(8), dp(10));
      ImageView icon = new ImageView(MainActivity.this);
      int size = dp(44);
      icon.setLayoutParams(new LinearLayout.LayoutParams(size, size));
      icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
      icon.setImageDrawable(entry.icon);
      row.addView(icon);
      TextView text = new TextView(MainActivity.this);
      text.setText(entry.label + "\n" + entry.pkg);
      text.setTextSize(16);
      text.setPadding(dp(16), 0, 0, 0);
      row.addView(text);
      return row;
    }
  }

  private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

  private List<AppEntry> loadLaunchableApps() {
    PackageManager pm = getPackageManager();
    Intent main = new Intent(Intent.ACTION_MAIN);
    main.addCategory(Intent.CATEGORY_LAUNCHER);
    List<ResolveInfo> infos = pm.queryIntentActivities(main, 0);
    Map<String, AppEntry> apps = new LinkedHashMap<>();
    Drawable defaultIcon = pm.getDefaultActivityIcon();
    for (ResolveInfo info : infos) {
      if (info.activityInfo == null) continue;
      String pkg = info.activityInfo.packageName;
      if (pkg == null || pkg.equals(getPackageName()) || apps.containsKey(pkg)) continue;
      CharSequence label = info.loadLabel(pm);
      Drawable icon;
      try { icon = info.loadIcon(pm); } catch (Throwable t) { icon = defaultIcon; }
      apps.put(pkg, new AppEntry(label == null || label.length() == 0 ? pkg : label.toString(), pkg, icon == null ? defaultIcon : icon));
    }
    List<AppEntry> list = new ArrayList<>(apps.values());
    final Collator collator = Collator.getInstance(Locale.getDefault());
    Collections.sort(list, (a, b) -> collator.compare(a.label, b.label));
    return list;
  }

  private String key() {
    String p = selectedPkg, a = activity.getText().toString().trim();
    return a.isEmpty() ? p : new android.content.ComponentName(p, a.startsWith(".") ? p + a : a).flattenToString();
  }

  @Override protected void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (request == PICK_ICON) {
      if (result != RESULT_OK || data == null || data.getData() == null || selectedPkg.isEmpty()) return;
      pendingUri = data.getData();
      Intent crop = new Intent(this, CropActivity.class);
      crop.setData(pendingUri);
      startActivityForResult(crop, CROP_ICON);
      return;
    }
    if (request != CROP_ICON || result != RESULT_OK || data == null || selectedPkg.isEmpty() || pendingUri == null) return;
    try {
      Bitmap decoded = ImageUtil.decode(getContentResolver(), pendingUri);
      int side = data.getIntExtra(CropActivity.EXTRA_SIDE, Math.min(decoded.getWidth(), decoded.getHeight()));
      int x = data.getIntExtra(CropActivity.EXTRA_LEFT, (decoded.getWidth() - side) / 2);
      int y = data.getIntExtra(CropActivity.EXTRA_TOP, (decoded.getHeight() - side) / 2);
      side = Math.max(1, Math.min(side, Math.min(decoded.getWidth(), decoded.getHeight())));
      x = Math.max(0, Math.min(x, decoded.getWidth() - side));
      y = Math.max(0, Math.min(y, decoded.getHeight() - side));
      Bitmap square = Bitmap.createBitmap(decoded, x, y, side, side);
      Bitmap icon = Bitmap.createScaledBitmap(square, ICON_SIZE, ICON_SIZE, true);
      if (icon != square) square.recycle();
      if (decoded != square && !decoded.isRecycled()) decoded.recycle();

      File dir = new File(getFilesDir(), "icons");
      if (!dir.exists() && !dir.mkdirs()) throw new Exception("无法创建图标目录");
      File out = new File(dir, Integer.toHexString(key().hashCode()) + ".png");
      try (FileOutputStream fos = new FileOutputStream(out)) {
        if (!icon.compress(Bitmap.CompressFormat.PNG, 100, fos)) throw new Exception("无法写入图标");
      }
      icon.recycle();

      SharedPreferences prefs = getSharedPreferences("eta_iconchanger", 0);
      long gen = prefs.getLong("generation", 0) + 1;
      SharedPreferences.Editor e = prefs.edit();
      e.putString(key(), out.getAbsolutePath());
      e.putLong("generation", gen);
      String p = selectedPkg;
      if (activity.getText().toString().trim().isEmpty()) {
        e.remove("clear:" + p);
        e.putString(p, out.getAbsolutePath());
        e.putString("pending:" + p, String.valueOf(gen));
      }
      e.apply();
      updateHookStatus();
      notifyLauncher(this, p);
      if (activity.getText().toString().trim().isEmpty()) {
        status.setText("已保存：" + selectedLabel + "，正在重载桌面…");
        final String savedPng = out.getAbsolutePath();
        new Thread(() -> {
          RootUtil.Result rootResult = RootUtil.checkRoot();
          if (rootResult.ok && String.valueOf(gen).equals(prefs.getString("pending:" + p, null))) {
            RootUtil.Result write = RootUtil.writeIcon(p, savedPng);
            if (write.ok && String.valueOf(gen).equals(prefs.getString("pending:" + p, null))) {
              prefs.edit().remove("pending:" + p).apply();
            }
            RootUtil.Result restart = RootUtil.restartLauncher();
            runOnUiThread(() -> status.setText(restart.ok
                ? "已保存并请求重启桌面。返回后请查看上方回执。" : "已保存，请手动重启桌面。"));
            return;
          }
          runOnUiThread(() -> status.setText("已保存，返回桌面后再来查看回执。"));
        }, "eta-root-apply").start();
      } else {
        status.setText("已保存（Activity 单独图标）。需启用 LSPosed 作用域并重启桌面。");
      }
    } catch (Throwable t) {
      status.setText("保存失败：" + (t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage()));
    }
  }

  private static void notifyLauncher(Context ctx, String p) {
    try {
      Intent intent = new Intent("com.oplus.uxdesign.action.ICON_UPDATED");
      intent.setPackage("com.android.launcher");
      ArrayList<String> list = new ArrayList<>();
      list.add(p);
      intent.putStringArrayListExtra("android.intent.extra.PACKAGES", list);
      ctx.getApplicationContext().sendBroadcast(intent);
    } catch (Throwable ignored) { }
  }
}
