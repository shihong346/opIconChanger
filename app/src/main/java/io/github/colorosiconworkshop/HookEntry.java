package io.github.colorosiconworkshop;

import android.app.Activity;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import androidx.annotation.NonNull;
import io.github.libxposed.api.XposedModule;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

public final class HookEntry extends XposedModule {
  private static final String TAG = "ColorOSIconWorkshop";
  private static final String AUTHORITY_URI = "content://" + IconProvider.AUTHORITY;
  private static final File CHOOSE_DIR = new File("/data/oplus/uxicons/choose");
  private static final ConcurrentHashMap<String, Bitmap> CACHE = new ConcurrentHashMap<>();
  private static final AtomicBoolean PROCESSING = new AtomicBoolean(false);

  @Override public void onPackageReady(@NonNull PackageReadyParam param) {
    if (!"com.android.launcher".equals(param.getPackageName())) return;
    hookIconLoader(param.getClassLoader());
    hookLauncherResume(param.getClassLoader());
  }

  private void hookIconLoader(ClassLoader cl) {
    try {
      Class<?> bitmapInfo = Class.forName("com.android.launcher3.icons.BitmapInfo", false, cl);
      Method fromBitmap = bitmapInfo.getDeclaredMethod("fromBitmap", Bitmap.class);
      fromBitmap.setAccessible(true);
      // ColorOS may load different apps through the Oplus subclass or the base class.
      for (String className : new String[]{
          "com.android.launcher3.icons.OplusLauncherActivityCachingLogic",
          "com.android.launcher3.icons.LauncherActivityCachingLogic"}) {
        try {
          Class<?> logic = Class.forName(className, false, cl);
          Method load = logic.getDeclaredMethod("loadIcon", Context.class, android.content.pm.LauncherActivityInfo.class);
          hook(load).intercept(chain -> {
            try {
              Context context = (Context) chain.getArg(0);
              android.content.pm.LauncherActivityInfo info = (android.content.pm.LauncherActivityInfo) chain.getArg(1);
              ComponentName component = info.getComponentName();
              Bitmap bitmap = loadOverride(context, component);
              if (bitmap != null) {
                Object shaped = createSystemShapedIcon(context, cl, bitmap);
                if (shaped != null) return shaped;
                return fromBitmap.invoke(null, bitmap);
              }
            } catch (Throwable t) {
              log(Log.WARN, TAG, "icon override failed; use original", t);
            }
            return chain.proceed();
          });
          log(Log.INFO, TAG, "hooked " + className + ".loadIcon");
        } catch (Throwable t) {
          log(Log.WARN, TAG, "hook " + className + " failed", t);
        }
      }
    } catch (Throwable t) {
      log(Log.ERROR, TAG, "icon hook setup failed", t);
    }
  }

  private static Object createSystemShapedIcon(Context context, ClassLoader cl, Bitmap bitmap) {
    try {
      Class<?> iconsCls = Class.forName("com.android.launcher3.icons.LauncherIcons", false, cl);
      Object icons = iconsCls.getMethod("obtain", Context.class).invoke(null, context);
      if (icons == null) return null;
      try {
        Drawable drawable = new BitmapDrawable(context.getResources(), bitmap);
        Method create = iconsCls.getMethod("createBadgedIconBitmap", Drawable.class);
        return create.invoke(icons, drawable);
      } finally {
        try { iconsCls.getMethod("close").invoke(icons); } catch (Throwable ignored) { }
      }
    } catch (Throwable t) {
      Log.w(TAG, "system icon shaping failed; fallback raw bitmap: " + t.getMessage());
      return null;
    }
  }

  private void hookLauncherResume(ClassLoader cl) {
    for (String name : new String[]{"com.android.launcher.Launcher", "com.android.launcher3.Launcher"}) {
      try {
        Class<?> clazz = Class.forName(name, false, cl);
        Method onResume = clazz.getDeclaredMethod("onResume");
        hook(onResume).intercept(chain -> {
          Object result = chain.proceed();
          try {
            Object self = chain.getThisObject();
            if (self instanceof Context) {
              Context context = (Context) self;
              processRefreshMarker(context);
              startPendingWorker(context);
            }
          } catch (Throwable t) {
            log(Log.WARN, TAG, "refresh failed", t);
          }
          return result;
        });
        log(Log.INFO, TAG, "hooked " + name + ".onResume");
      } catch (Throwable ignored) { }
    }
  }

  private static void startPendingWorker(Context context) {
    if (!PROCESSING.compareAndSet(false, true)) return;
    Context appContext = context.getApplicationContext() == null ? context : context.getApplicationContext();
    new Thread(() -> {
      try {
        ArrayList<String> changed = processPending(appContext);
        if (!changed.isEmpty()) {
          new Handler(Looper.getMainLooper()).post(() -> triggerIconRefresh(appContext, changed));
        }
      } catch (Throwable t) {
        Log.w(TAG, "process pending failed", t);
      } finally {
        PROCESSING.set(false);
      }
    }, "icon-workshop-writer").start();
  }

  private static ArrayList<String> processPending(Context context) {
    ArrayList<String> changed = new ArrayList<>();
    try {
      ContentResolver resolver = context.getContentResolver();
      Uri base = Uri.parse(AUTHORITY_URI);
      Bundle pending = resolver.call(base, "pending", null, null);
      if (pending == null) return changed;
      ArrayList<String> keys = pending.getStringArrayList("keys");
      long[] gens = pending.getLongArray("gens");
      ArrayList<String> clearKeys = pending.getStringArrayList("clearKeys");
      long[] clearGens = pending.getLongArray("clearGens");
      if (keys == null || gens == null || keys.size() != gens.length) return changed;
      for (int i = 0; i < keys.size(); i++) {
        String pkg = keys.get(i);
        if (pkg == null || pkg.contains("/")) continue;
        long gen = gens[i];
        try {
          Uri iconUri = Uri.parse(AUTHORITY_URI + "/icon?key=" + Uri.encode(pkg));
          byte[] data;
          try (InputStream in = resolver.openInputStream(iconUri)) {
            if (in == null) continue;
            data = readAll(in, 8 * 1024 * 1024);
          }
          if (data == null || data.length == 0) continue;
          boolean ok = writeChoosePng(context, pkg, data);
          if (!ok) ok = writeViaUxFileUtils(context, pkg, data);
          if (ok) {
            Bundle ack = new Bundle();
            ack.putLong("generation", gen);
            resolver.call(base, "ack", "pending:" + pkg, ack);
            if (!changed.contains(pkg)) changed.add(pkg);
          }
        } catch (Throwable t) {
          Log.w(TAG, "write icon failed for " + pkg, t);
        }
      }
      if (clearKeys != null && clearGens != null && clearKeys.size() == clearGens.length) {
        for (int i = 0; i < clearKeys.size(); i++) {
          String pkg = clearKeys.get(i);
          if (pkg == null || pkg.contains("/")) continue;
          long gen = clearGens[i];
          try {
            boolean ok = deleteChooseFiles(context, pkg);
            if (ok) {
              Bundle ack = new Bundle();
              ack.putLong("generation", gen);
              resolver.call(base, "ack", "clear:" + pkg, ack);
              if (!changed.contains(pkg)) changed.add(pkg);
            }
          } catch (Throwable t) {
            Log.w(TAG, "clear icon failed for " + pkg, t);
          }
        }
      }
    } catch (Throwable t) {
      Log.w(TAG, "pending query failed", t);
    }
    return changed;
  }

  private static boolean deleteChooseFiles(Context context, String pkg) {
    boolean ok = true;
    File png = new File(CHOOSE_DIR, pkg + ".png");
    File cfg = new File(CHOOSE_DIR, pkg + ".cfg");
    if (png.exists() && !png.delete()) ok = false;
    if (cfg.exists() && !cfg.delete()) ok = false;
    if (!ok) {
      try {
        Class<?> clazz = null;
        for (ClassLoader cl : new ClassLoader[]{context.getClassLoader(), Activity.class.getClassLoader(), ClassLoader.getSystemClassLoader()}) {
          if (cl == null) continue;
          try { clazz = cl.loadClass("com.oplus.uxicon.ui.util.UxFileUtils"); break; } catch (Throwable ignored) { }
        }
        if (clazz != null) {
          Method delete = clazz.getMethod("deleteEditDrawable", String.class);
          ok = Boolean.TRUE.equals(delete.invoke(null, pkg));
        }
      } catch (Throwable t) {
        Log.w(TAG, "UxFileUtils delete failed: " + t.getMessage());
      }
    }
    return ok && !png.exists() && !cfg.exists();
  }

  private static byte[] readAll(InputStream in, int limit) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    byte[] buf = new byte[16384];
    int total = 0, n;
    while ((n = in.read(buf)) > 0) {
      total += n;
      if (total > limit) return null;
      out.write(buf, 0, n);
    }
    return out.toByteArray();
  }

  private static boolean writeChoosePng(Context context, String pkg, byte[] data) {
    try {
      File dir = CHOOSE_DIR;
      if (!dir.isDirectory() && !dir.mkdirs()) return false;
      File target = new File(dir, pkg + ".png");
      File tmp = new File(dir, "." + pkg + ".png.tmp");
      try (FileOutputStream fos = new FileOutputStream(tmp)) {
        fos.write(data);
      }
      tmp.setReadable(true, false);
      if (!tmp.renameTo(target)) {
        try (FileOutputStream fos = new FileOutputStream(target)) {
          fos.write(data);
        }
        tmp.delete();
      }
      target.setReadable(true, false);
      return target.isFile() && target.length() > 0;
    } catch (Throwable t) {
      Log.w(TAG, "direct choose write failed: " + t.getMessage());
      return false;
    }
  }

  private static boolean writeViaUxFileUtils(Context context, String pkg, byte[] data) {
    try {
      Bitmap bitmap = BitmapFactory.decodeByteArray(data, 0, data.length);
      if (bitmap == null) return false;
      Drawable drawable = new BitmapDrawable(context.getResources(), bitmap);
      Class<?> clazz = null;
      for (ClassLoader cl : new ClassLoader[]{context.getClassLoader(), Activity.class.getClassLoader(), ClassLoader.getSystemClassLoader()}) {
        if (cl == null) continue;
        try { clazz = cl.loadClass("com.oplus.uxicon.ui.util.UxFileUtils"); break; } catch (Throwable ignored) { }
      }
      if (clazz == null) return false;
      Method save = clazz.getMethod("saveEditDrawableToDir", Drawable.class, String.class, String.class, String.class);
      return Boolean.TRUE.equals(save.invoke(null, drawable, pkg, pkg, "iconworkshop_icon"));
    } catch (Throwable t) {
      Log.w(TAG, "UxFileUtils write failed: " + t.getMessage());
      return false;
    }
  }

  private static void processRefreshMarker(Context context) {
    try {
      File marker = new File(CHOOSE_DIR, "iconworkshop_refresh.txt");
      if (!marker.isFile() || marker.length() > 64 * 1024) return;
      ArrayList<String> packages = new ArrayList<>();
      java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(new java.io.FileInputStream(marker), "UTF-8"));
      try {
        String line;
        while ((line = reader.readLine()) != null) {
          line = line.trim();
          if (line.matches("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+") && !packages.contains(line)) packages.add(line);
        }
      } finally { reader.close(); }
      if (!marker.delete() || packages.isEmpty()) return;
      triggerIconRefresh(context, packages);
    } catch (Throwable ignored) { }
  }

  private static void triggerIconRefresh(Context context, ArrayList<String> packages) {
    Intent intent = new Intent("com.oplus.uxdesign.action.ICON_UPDATED");
    intent.putStringArrayListExtra("android.intent.extra.PACKAGES", packages);
    try {
      Class<?> appStateCls = context.getClassLoader().loadClass("com.android.launcher3.LauncherAppState");
      Object appState = appStateCls.getMethod("getInstance", Context.class).invoke(null, context);
      Object model = appState == null ? null : appStateCls.getMethod("getModel").invoke(appState);
      if (model != null) {
        model.getClass().getMethod("onBroadcastIntent", Intent.class).invoke(model, intent);
      } else {
        context.sendBroadcast(intent);
      }
    } catch (Throwable t) {
      try { context.sendBroadcast(intent); } catch (Throwable ignored) { }
    }
  }

  private static Bitmap loadOverride(Context context, ComponentName component) {
    ContentResolver resolver = context.getContentResolver();
    Uri base = Uri.parse(AUTHORITY_URI);
    String[] keys = {component.flattenToString(), component.getPackageName()};
    for (String key : keys) {
      try {
        Bundle result = resolver.call(base, "lookup", key, null);
        if (result == null || !result.getBoolean("present", false)) continue;
        long generation = result.getLong("generation", 0);
        String cacheKey = key + "#" + generation;
        Bitmap bitmap = CACHE.get(cacheKey);
        if (bitmap != null && !bitmap.isRecycled()) return bitmap;
        Uri iconUri = Uri.parse(AUTHORITY_URI + "/icon?key=" + Uri.encode(key));
        try (InputStream in = resolver.openInputStream(iconUri)) {
          if (in == null) continue;
          Bitmap decoded = BitmapFactory.decodeStream(in);
          if (decoded != null) {
            CACHE.put(cacheKey, decoded);
            return decoded;
          }
        }
      } catch (Throwable t) {
        // Provider not installed/readable -> keep the original icon for this key.
      }
    }
    return null;
  }
}
