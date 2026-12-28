package io.eta.iconchanger;

import android.content.ComponentName;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.util.LruCache;
import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** One snapshot per generation; no binder lookups for unconfigured applications. */
final class IconStore implements IconCallbacks.Images {
  static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> new Thread(r, "icon-workshop"));
  private final Consumer<Context> firstSync;
  private final File choose;
  private final AtomicBoolean started = new AtomicBoolean();
  private volatile Index index;

  private static final class Index {
    final long generation;
    final Set<String> keys;
    final boolean localOnly;
    final Map<String, Integer> reported = new HashMap<>();
    final LruCache<String, IconCallbacks.Pick> cache = new LruCache<String, IconCallbacks.Pick>(12 * 1024) {
      @Override protected int sizeOf(String key, IconCallbacks.Pick pick) {
        return Math.max(1, pick.bitmap.getAllocationByteCount() / 1024);
      }
    };

    Index(long generation, Set<String> keys, boolean localOnly) {
      this.generation = generation;
      this.keys = Collections.unmodifiableSet(keys);
      this.localOnly = localOnly;
    }
  }

  IconStore(Consumer<Context> firstSync) { this(firstSync, HookEntry.CHOOSE); }
  IconStore(Consumer<Context> firstSync, File choose) {
    this.firstSync = firstSync;
    this.choose = choose;
  }

  static Uri uri(String key) { return Uri.parse(HookEntry.BASE + "/icon?key=" + Uri.encode(key)); }

  void sync(Context context, Bundle data, Set<String> changed) {
    long generation = data.getLong("generation", 0);
    ArrayList<String> active = data.getStringArrayList("active14");
    Set<String> keys = new HashSet<>();
    for (String key : active) if (IconKeys.validKey(key)) keys.add(key);
    Index old = index;
    if (old != null && !old.localOnly && old.generation == generation && old.keys.equals(keys)) return;
    Index next = new Index(generation, keys, false);
    // Prime the common, small configuration entirely on the worker. Large sets
    // stay bounded; evicted entries are read only if that specific app is bound.
    if (keys.size() <= 10) for (String key : keys) read(context, next, key);
    publish(old, next, changed);
  }

  void useNativeFallback(Set<String> changed) {
    // A temporary provider outage must not drop a working in-memory mapping.
    Index old = index;
    if (old != null && !old.localOnly) return;
    File[] files = choose.listFiles();
    Set<String> keys = new HashSet<>();
    long stamp = 0;
    if (files != null) for (File file : files) {
      String name = file.getName();
      if (!name.endsWith(".png")) continue;
      String pkg = name.substring(0, name.length() - 4);
      if (IconKeys.readablePng(choose, pkg) == null) continue;
      keys.add(pkg);
      stamp += file.lastModified() ^ file.length();
    }
    if (old != null && old.generation == stamp && old.keys.equals(keys)) return;
    publish(old, new Index(stamp, keys, true), changed);
  }

  private void publish(Index old, Index next, Set<String> changed) {
    if (old != null) for (String key : old.keys) changed.add(IconKeys.packageOf(key));
    for (String key : next.keys) changed.add(IconKeys.packageOf(key));
    index = next;
  }

  void addCurrentPackages(Set<String> changed) {
    Index current = index;
    if (current != null) for (String key : current.keys) changed.add(IconKeys.packageOf(key));
  }

  @Override public IconCallbacks.Pick get(Context context, ComponentName component) {
    Index current = index;
    if (current == null) {
      if (started.compareAndSet(false, true)) firstSync.accept(context);
      return null; // publish() will request a targeted rebind, including cold-start cache hits
    }
    if (current.keys.isEmpty()) return null;
    String key = component.flattenToString();
    String pkg = component.getPackageName();
    IconCallbacks.Pick image = current.keys.contains(key) ? read(context, current, key) : null;
    if (image == null && current.keys.contains(pkg)) image = read(context, current, pkg);
    if (image == null && (current.keys.contains(key) || current.keys.contains(pkg))) {
      reportStage(context, current, pkg, 1);
    }
    return image;
  }

  private IconCallbacks.Pick read(Context context, Index current, String key) {
    IconCallbacks.Pick cached = current.cache.get(key);
    if (cached != null && !cached.bitmap.isRecycled()) return cached;
    Bitmap bitmap = null;
    if (!current.localOnly) {
      try (InputStream input = context.getContentResolver().openInputStream(uri(key))) {
        if (input != null) bitmap = BitmapFactory.decodeStream(input);
      } catch (Exception ignored) { /* a migrated or inaccessible provider may still have a PNG */ }
    }
    if (bitmap == null && IconKeys.validPackage(key)) {
      File file = IconKeys.readablePng(choose, key);
      if (file != null) {
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
        opts.inJustDecodeBounds = false;
        opts.inSampleSize = 1;
        while (Math.max(opts.outWidth, opts.outHeight) / opts.inSampleSize > 768) opts.inSampleSize *= 2;
        bitmap = BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
      }
    }
    if (bitmap == null || bitmap.isRecycled()) return null;
    IconCallbacks.Pick pick = new IconCallbacks.Pick(bitmap, key, current.generation);
    current.cache.put(key, pick);
    return pick;
  }

  @Override public void report(Context context, IconCallbacks.Pick image, int stage) {
    Index current = index;
    if (current == null || current.generation != image.generation) return;
    reportStage(context, current, IconKeys.packageOf(image.key), stage);
  }

  private void reportStage(Context context, Index current, String pkg, int stage) {
    if (current.localOnly) return;
    synchronized (current.reported) {
      Integer last = current.reported.get(pkg);
      if (last != null && last >= stage) return;
      current.reported.put(pkg, stage);
    }
    Context app = context.getApplicationContext();
    WORKER.execute(() -> {
      try {
        if (app == null || index != current) return;
        Bundle hit = new Bundle();
        hit.putLong("generation", current.generation);
        hit.putInt("stage", stage);
        app.getContentResolver().call(Uri.parse(HookEntry.BASE), "hit14", pkg, hit);
      } catch (Exception ignored) { /* diagnostics must not interfere with rendering */ }
    });
  }
}
