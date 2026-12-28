package io.eta.iconchanger;

import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.LauncherActivityInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import io.github.libxposed.api.XposedModule;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/** libxposed 102 entry. Only the ColorOS home process needs to load this module. */
public final class HookEntry extends XposedModule {
  static final String TAG = "EtaIconChanger";
  static final String HOME = "com.android.launcher";
  static final String BASE = "content://" + IconProvider.AUTHORITY;
  static final File CHOOSE = new File("/data/oplus/uxicons/choose");
  private final AtomicBoolean installed = new AtomicBoolean();
  private final AtomicBoolean queued = new AtomicBoolean();
  private final AtomicBoolean firstResume = new AtomicBoolean(true);
  private final AtomicBoolean rebind = new AtomicBoolean();
  private final IconStore store = new IconStore(this::requestSync);
  private volatile int flags;

  @Override public void onPackageReady(PackageReadyParam param) {
    if (!HOME.equals(param.getPackageName()) || !installed.compareAndSet(false, true)) return;
    ClassLoader cl = param.getClassLoader();
    final IconCallbacks callbacks;
    try {
      Class<?> info = cl.loadClass("com.android.launcher3.icons.BitmapInfo");
      callbacks = new IconCallbacks(store, info);
    } catch (Throwable t) {
      log(Log.ERROR, TAG, "1.4: BitmapInfo unavailable", t);
      hookResume(cl);
      return;
    }
    for (String name : new String[]{"OplusLauncherActivityCachingLogic", "LauncherActivityCachingLogic"}) {
      try {
        Method m = cl.loadClass("com.android.launcher3.icons." + name)
            .getDeclaredMethod("loadIcon", Context.class, LauncherActivityInfo.class);
        if (m.getReturnType() != callbacks.infoClass) continue;
        hook(m).intercept(callbacks::load);
        flags |= 1;
      } catch (Throwable t) { log(Log.WARN, TAG, "1.4: " + name + ".loadIcon unavailable", t); }
    }
    try {
      Class<?> item = cl.loadClass("com.android.launcher3.model.data.ItemInfoWithIcon");
      Method create = item.getDeclaredMethod("newIcon", int.class, Context.class);
      if (!Drawable.class.isAssignableFrom(create.getReturnType())) throw new NoSuchMethodException("newIcon");
      hook(create).intercept(callbacks::display);
      flags |= 2;
      // On ColorOS this runs AFTER newIcon(). Only decline a fancy icon for the
      // exact drawable we just produced. Do not disable the system theme globally.
      Method fancy = cl.loadClass("com.android.launcher3.OplusBubbleTextView").getDeclaredMethod(
          "applyFancyIcon", ComponentName.class, create.getReturnType(), item);
      if (fancy.getReturnType() == boolean.class) {
        hook(fancy).intercept(callbacks::fancy);
        flags |= 4;
      }
    } catch (Throwable t) { log(Log.WARN, TAG, "1.4: display hook incomplete, flags=" + flags, t); }
    try {
      for (Method m : cl.loadClass("com.android.common.util.IconUtils").getDeclaredMethods()) {
        if (!"getMorphIconDrawable".equals(m.getName()) || m.getReturnType() != Drawable.class) continue;
        Class<?>[] p = m.getParameterTypes();
        if (p.length != 3 || p[0] != Context.class || p[2] != ComponentName.class) continue;
        hook(m).intercept(callbacks::morph);
        flags |= 8;
        break;
      }
    } catch (Throwable t) { log(Log.WARN, TAG, "1.4: morph hook unavailable", t); }
    hookResume(cl);
    log(Log.INFO, TAG, "1.4: installed; cache/display/fancy/morph flags=" + flags);
  }

  private void hookResume(ClassLoader cl) {
    for (String name : new String[]{"com.android.launcher.Launcher", "com.android.launcher3.Launcher"}) {
      try {
        Method m = cl.loadClass(name).getDeclaredMethod("onResume");
        hook(m).intercept(chain -> {
          Object result = chain.proceed();
          try {
            Object self = chain.getThisObject();
            if (self instanceof Context) {
              // A cold-start cache lookup can happen before any workspace view has bound.
              if (firstResume.getAndSet(false)) rebind.set(true);
              requestSync((Context) self);
            }
          } catch (Throwable t) { Log.w(TAG, "resume sync unavailable", t); }
          return result;
        });
        return; // the subclass calls its parent; do not queue two refreshes
      } catch (Throwable t) { log(Log.WARN, TAG, "1.4: " + name + ".onResume unavailable", t); }
    }
  }

  private void requestSync(Context context) {
    Context app = context.getApplicationContext();
    if (app == null || !queued.compareAndSet(false, true)) return;
    IconStore.WORKER.execute(() -> {
      queued.set(false);
      Set<String> changed = new LinkedHashSet<>();
      try {
        ContentResolver resolver = app.getContentResolver();
        Uri base = Uri.parse(BASE);
        Bundle pending = resolver.call(base, "pending", null, null);
        if (pending == null || pending.getStringArrayList("active14") == null) {
          throw new IllegalStateException("No 1.4 index");
        }
        store.sync(app, pending, changed);
        Bundle status = new Bundle();
        status.putInt("version", 14);
        status.putInt("flags", flags);
        resolver.call(base, "hookSeen", null, status);
        processPending(app, pending, false, changed);
        processPending(app, pending, true, changed);
      } catch (Throwable t) {
        store.useNativeFallback(changed);
        Log.w(TAG, "1.4: icon provider unavailable; falling back to chosen PNGs", t);
      }
      if (rebind.getAndSet(false)) store.addCurrentPackages(changed);
      readMarker(changed);
      if (!changed.isEmpty()) {
        ArrayList<String> packages = new ArrayList<>(changed);
        new Handler(Looper.getMainLooper()).post(() -> refresh(app, packages));
      }
    });
  }

  /** Keep the existing 1.3 launcher-assisted save/clear queue for non-root users. */
  private static void processPending(Context app, Bundle pending, boolean clear, Set<String> changed) {
    ArrayList<String> keys = pending.getStringArrayList(clear ? "clearKeys" : "keys");
    long[] gens = pending.getLongArray(clear ? "clearGens" : "gens");
    if (keys == null || gens == null || keys.size() != gens.length) return;
    for (int i = 0; i < keys.size(); i++) {
      String pkg = keys.get(i);
      if (!IconKeys.validPackage(pkg)) continue;
      try {
        boolean ok = clear ? deleteNative(app, pkg) : saveNative(app, pkg);
        if (!ok) continue;
        changed.add(pkg);
        Bundle ack = new Bundle();
        ack.putLong("generation", gens[i]);
        app.getContentResolver().call(Uri.parse(BASE), "ack", (clear ? "clear:" : "pending:") + pkg, ack);
      } catch (Throwable t) { Log.w(TAG, "pending icon could not be applied", t); }
    }
  }

  private static boolean saveNative(Context app, String pkg) throws Exception {
    Bitmap image;
    try (InputStream input = app.getContentResolver().openInputStream(IconStore.uri(pkg))) {
      if (input == null || (image = BitmapFactory.decodeStream(input)) == null) return false;
    }
    try {
      Class<?> utils = app.getClassLoader().loadClass("com.oplus.uxicon.ui.util.UxFileUtils");
      Method save = utils.getMethod("saveEditDrawableToDir", Drawable.class, String.class, String.class, String.class);
      if (Boolean.TRUE.equals(save.invoke(null, new BitmapDrawable(app.getResources(), image), pkg, pkg, "eta_icon"))) return true;
    } catch (ReflectiveOperationException ignored) { /* Older launchers take a plain PNG. */ }
    if (!CHOOSE.isDirectory() && !CHOOSE.mkdirs()) return false;
    File target = new File(CHOOSE, pkg + ".png");
    File tmp = File.createTempFile("eta-", ".tmp", CHOOSE);
    try {
      try (FileOutputStream stream = new FileOutputStream(tmp)) {
        if (!image.compress(Bitmap.CompressFormat.PNG, 100, stream)) return false;
      }
      tmp.setReadable(true, false);
      return tmp.renameTo(target);
    } finally { if (tmp.exists()) tmp.delete(); }
  }

  private static boolean deleteNative(Context app, String pkg) {
    File png = new File(CHOOSE, pkg + ".png"), cfg = new File(CHOOSE, pkg + ".cfg");
    if ((!png.exists() || png.delete()) && (!cfg.exists() || cfg.delete())) return true;
    try {
      Class<?> utils = app.getClassLoader().loadClass("com.oplus.uxicon.ui.util.UxFileUtils");
      utils.getMethod("deleteEditDrawable", String.class).invoke(null, pkg);
    } catch (ReflectiveOperationException ignored) { }
    return !png.exists() && !cfg.exists();
  }

  private static void readMarker(Set<String> changed) {
    File f = new File(CHOOSE, "eta_refresh.txt");
    try {
      if (!f.isFile() || f.length() > 65536) return;
      try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"))) {
        String s;
        while ((s = r.readLine()) != null) if (IconKeys.validPackage(s.trim())) changed.add(s.trim());
      }
      f.delete();
    } catch (Exception e) { Log.w(TAG, "refresh marker not accessible"); }
  }

  private static void refresh(Context context, ArrayList<String> packages) {
    Intent intent = new Intent("com.oplus.uxdesign.action.ICON_UPDATED");
    intent.setPackage(HOME);
    intent.putStringArrayListExtra("android.intent.extra.PACKAGES", packages);
    try {
      Class<?> state = context.getClassLoader().loadClass("com.android.launcher3.LauncherAppState");
      Object instance = state.getMethod("getInstance", Context.class).invoke(null, context);
      Object model = state.getMethod("getModel").invoke(instance);
      model.getClass().getMethod("onBroadcastIntent", Intent.class).invoke(model, intent);
    } catch (Throwable t) {
      try { context.sendBroadcast(intent); } catch (Throwable e) { Log.w(TAG, "launcher refresh unavailable", e); }
    }
  }
}
