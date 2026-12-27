package io.github.colorosiconworkshop;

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
  static final String AUTHORITY = "io.github.colorosiconworkshop.icons";
  private static final String PREFS = "icon_workshop";

  @Override public boolean onCreate() { return true; }

  @Override public Bundle call(String method, String arg, Bundle extras) {
    SharedPreferences prefs = getContext().getSharedPreferences(PREFS, 0);
    if ("lookup".equals(method) && arg != null) {
      String path = prefs.getString(arg, null);
      Bundle out = new Bundle();
      out.putLong("generation", prefs.getLong("generation", 0));
      out.putBoolean("present", path != null && new File(path).isFile());
      return out;
    }
    if ("pending".equals(method)) {
      ArrayList<String> keys = new ArrayList<>();
      ArrayList<Long> gens = new ArrayList<>();
      ArrayList<String> clearKeys = new ArrayList<>();
      ArrayList<Long> clearGens = new ArrayList<>();
      for (Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
        String name = entry.getKey();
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
    String key = uri.getQueryParameter("key");
    if (key == null) throw new FileNotFoundException("missing key");
    String path = getContext().getSharedPreferences(PREFS, 0).getString(key, null);
    if (path == null) throw new FileNotFoundException("no icon for " + key);
    File file = new File(path);
    if (!file.isFile()) throw new FileNotFoundException(path);
    return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
  }

  @Override public String getType(Uri uri) { return "image/png"; }
  @Override public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) { return null; }
  @Override public Uri insert(Uri uri, ContentValues values) { return null; }
  @Override public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }
  @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { return 0; }
}
