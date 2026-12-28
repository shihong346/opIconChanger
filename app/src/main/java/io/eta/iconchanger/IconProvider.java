package io.eta.iconchanger;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.ArrayList;
import java.util.Map;

/**
 * Read-only bridge plus small pending-request queue, so the launcher process can read
 * icon mappings/images that live in this module's private storage and write them into
 * the ColorOS native icon directory.
 */
public final class IconProvider extends ContentProvider {
  static final String AUTHORITY = "io.eta.iconchanger.icons";
  private static final String PREFS = "eta_iconchanger";

  @Override public boolean onCreate() {
    migrateLegacyPrefs();
    return true;
  }

  private void migrateLegacyPrefs() {
    try {
      SharedPreferences current = getContext().getSharedPreferences(PREFS, 0);
      if (current.getBoolean("migrated14", false)) return;
      SharedPreferences legacy = getContext().getSharedPreferences("icon_workshop", 0);
      Map<String, ?> old = legacy.getAll();
      if (old == null || old.isEmpty()) return;
      SharedPreferences.Editor editor = current.edit();
      for (Map.Entry<String, ?> entry : old.entrySet()) {
        if (current.contains(entry.getKey())) continue;
        Object value = entry.getValue();
        if (value instanceof String) editor.putString(entry.getKey(), (String) value);
        else if (value instanceof Long) editor.putLong(entry.getKey(), (Long) value);
        else if (value instanceof Boolean) editor.putBoolean(entry.getKey(), (Boolean) value);
        else if (value instanceof Integer) editor.putInt(entry.getKey(), (Integer) value);
        else if (value instanceof Float) editor.putFloat(entry.getKey(), (Float) value);
      }
      editor.putBoolean("migrated14", true).apply();
    } catch (Throwable ignored) { }
  }

  private void checkCaller() {
    if (android.os.Binder.getCallingUid() == android.os.Process.myUid()) return;
    if (!"com.android.launcher".equals(getCallingPackage())) throw new SecurityException("Launcher only");
  }

  @Override public Bundle call(String method, String arg, Bundle extras) {
    checkCaller();
    SharedPreferences prefs = getContext().getSharedPreferences(PREFS, 0);
    if ("lookup".equals(method) && arg != null) {
      String path = prefs.getString(arg, null);
      Bundle out = new Bundle();
      out.putLong("generation", prefs.getLong("generation", 0));
      out.putBoolean("present", path != null && new File(path).isFile());
      return out;
    }
    if ("hookSeen".equals(method)) {
      if (extras != null && extras.getInt("version") == 14) {
        prefs.edit().putLong("hook_ts14", System.currentTimeMillis())
            .putInt("hook_flags14", extras.getInt("flags")).apply();
      }
      return null;
    }
    if ("hit14".equals(method) && arg != null && extras != null) {
      long generation = extras.getLong("generation", -1);
      int stage = extras.getInt("stage", 0);
      if (generation == prefs.getLong("generation", 0) && IconKeys.validPackage(arg)
          && stage > 0 && stage <= 4) {
        String k = "hit14:" + arg;
        int previous = prefs.getLong(k, -1) == generation ? prefs.getInt(k + ":stage", 0) : 0;
        prefs.edit().putLong(k, generation).putInt(k + ":stage", Math.max(previous, stage)).apply();
      }
      return null;
    }
    if ("pending".equals(method)) {
      ArrayList<String> active = new ArrayList<>();
      ArrayList<String> keys = new ArrayList<>();
      ArrayList<Long> gens = new ArrayList<>();
      ArrayList<String> clearKeys = new ArrayList<>();
      ArrayList<Long> clearGens = new ArrayList<>();
      Map<String, ?> snapshot = prefs.getAll();
      for (Map.Entry<String, ?> entry : snapshot.entrySet()) {
        String name = entry.getKey();
        if (entry.getValue() instanceof String && IconKeys.validKey(name)
            && ((String) entry.getValue()).endsWith(".png")) active.add(name);
        boolean clear = name.startsWith("clear:");
        if (!name.startsWith("pending:") && !clear) continue;
        try {
          long gen = Long.parseLong(String.valueOf(entry.getValue()));
          if (clear) {
            clearKeys.add(name.substring("clear:".length()));
            clearGens.add(gen);
          } else {
            keys.add(name.substring("pending:".length()));
            gens.add(gen);
          }
        } catch (Throwable ignored) { }
      }
      Bundle out = new Bundle();
      Object generation = snapshot.get("generation");
      out.putLong("generation", generation instanceof Long ? (Long) generation : 0L);
      out.putStringArrayList("active14", active);
      out.putStringArrayList("keys", keys);
      long[] genArray = new long[gens.size()];
      for (int i = 0; i < genArray.length; i++) genArray[i] = gens.get(i);
      out.putLongArray("gens", genArray);
      out.putStringArrayList("clearKeys", clearKeys);
      long[] clearGenArray = new long[clearGens.size()];
      for (int i = 0; i < clearGenArray.length; i++) clearGenArray[i] = clearGens.get(i);
      out.putLongArray("clearGens", clearGenArray);
      return out;
    }
    if ("ack".equals(method) && arg != null) {
      String prefKey = (arg.startsWith("pending:") || arg.startsWith("clear:")) ? arg : "pending:" + arg;
      long gen = extras == null ? -1 : extras.getLong("generation", -1);
      String stored = prefs.getString(prefKey, null);
      if (stored != null && stored.equals(String.valueOf(gen))) {
        prefs.edit().remove(prefKey).apply();
      }
      return null;
    }
    return null;
  }

  @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
    checkCaller();
    String key = uri.getQueryParameter("key");
    if (!IconKeys.validKey(key) || !"r".equals(mode)) throw new FileNotFoundException("invalid request");
    String path = getContext().getSharedPreferences(PREFS, 0).getString(key, null);
    if (path == null) throw new FileNotFoundException("no icon for " + key);
    File file = new File(path);
    if (!file.isFile() || !file.getName().endsWith(".png")) throw new FileNotFoundException("missing icon");
    return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
  }

  @Override public String getType(Uri uri) { return "image/png"; }
  @Override public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) { return null; }
  @Override public Uri insert(Uri uri, ContentValues values) { return null; }
  @Override public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }
  @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { return 0; }
}
