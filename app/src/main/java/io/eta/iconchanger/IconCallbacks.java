package io.eta.iconchanger;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.LauncherActivityInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.InsetDrawable;
import android.util.Log;
import io.github.libxposed.api.XposedInterface.Chain;
import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/** Hooks are deliberately independent of the launcher's compile-time classes. */
final class IconCallbacks {
  interface Images {
    Pick get(Context context, ComponentName component);
    void report(Context context, Pick image, int stage);
  }

  static final class Pick {
    final Bitmap bitmap;
    final String key;
    final long generation;
    private Bitmap resized;

    Pick(Bitmap bitmap, String key, long generation) {
      this.bitmap = bitmap;
      this.key = key;
      this.generation = generation;
    }

    synchronized Bitmap fit(Bitmap template, Context context) {
      return fit(template, context, null);
    }

    synchronized Bitmap fit(Bitmap template, Context context, ShortcutStyle style) {
      if (template == null || template.isRecycled() || template.getWidth() <= 1 || template.getHeight() <= 1) return bitmap;
      int w = template.getWidth(), h = template.getHeight();
      if (w > 2048 || h > 2048) return bitmap;
      if (resized == null || resized.isRecycled() || resized.getWidth() != w || resized.getHeight() != h) {
        try {
          resized = style == null ? null : style.render(context, bitmap, template, w, h);
          if (resized == null) {
            ClassLoader loader = style == null ? contextLoader(context) : style.loader;
            resized = crop(w, h, context, loader);
          }
        } catch (RuntimeException | LinkageError e) {
          // Keep the 1.4 replacement even if the device cannot draw the mask.
          resized = Bitmap.createScaledBitmap(bitmap, w, h, true);
        }
      }
      return resized;
    }

    private static ClassLoader contextLoader(Context context) {
      try { return context == null ? null : context.getClassLoader(); }
      catch (RuntimeException | LinkageError ignored) { return null; }
    }

    private Bitmap crop(int w, int h, Context context, ClassLoader loader) {
      // Keep the launcher's canvas size. Always sample the saved image, not
      // the previously fitted cache entry, so display cannot add padding twice.
      float side = Math.min(w, h) * 5f / 6f;
      float left = (w - side) / 2f, top = (h - side) / 2f;
      float scale = side / Math.min(bitmap.getWidth(), bitmap.getHeight());
      Matrix matrix = new Matrix();
      matrix.setScale(scale, scale);
      matrix.postTranslate((side - bitmap.getWidth() * scale) / 2f, (side - bitmap.getHeight() * scale) / 2f);
      BitmapShader shader = new BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
      shader.setLocalMatrix(matrix);
      Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
      paint.setShader(shader);
      Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
      out.setDensity(bitmap.getDensity());
      Path mask = launcherMask(context, Math.round(side), loader);
      if (mask == null || mask.isEmpty()) {
        AdaptiveIconDrawable system = new AdaptiveIconDrawable(new ColorDrawable(0), new ColorDrawable(0));
        system.setBounds(0, 0, Math.round(side), Math.round(side));
        mask = system.getIconMask();
      }
      if (mask == null || mask.isEmpty()) throw new IllegalStateException("No system icon mask");
      Canvas canvas = new Canvas(out);
      canvas.translate(left, top);
      canvas.drawPath(mask, paint);
      return out;
    }

    private static Path launcherMask(Context context, int side, ClassLoader loader) {
      if (context == null && loader == null) return null;
      try {
        Class<?> graphics = Class.forName("com.android.launcher3.icons.GraphicsUtils", false, loader);
        Method getShapePath = graphics.getMethod("getShapePath", int.class, Context.class);
        Object value = getShapePath.invoke(null, side, context);
        return value instanceof Path && !((Path) value).isEmpty() ? (Path) value : null;
      } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
        return null;
      }
    }
  }

  /** Reuse ColorOS's own shortcut-icon conversion before applying a local mask. */
  static final class ShortcutStyle {
    private final Method convert, defaultTheme, uxEnabled, shapePath;
    final ClassLoader loader;

    ShortcutStyle(ClassLoader loader) {
      this.loader = loader;
      convert = method(loader, "com.oplus.basecommon.util.BitmapUtils", "convertToThemeStyle",
          Bitmap.class, Context.class, Bitmap.class, boolean.class, boolean.class);
      defaultTheme = method(loader, "com.android.launcher.theme.OplusUIEngine", "isDefaultTheme",
          boolean.class);
      uxEnabled = method(loader, "rq3", "O", boolean.class);
      shapePath = method(loader, "com.android.launcher3.icons.GraphicsUtils", "getShapePath",
          Path.class, int.class, Context.class);
    }

    private static Method method(ClassLoader loader, String owner, String name, Class<?> result,
        Class<?>... args) {
      try {
        Class<?> type = Class.forName(owner, false, loader);
        Method method = type.getMethod(name, args);
        int modifiers = method.getModifiers();
        return java.lang.reflect.Modifier.isStatic(modifiers) && method.getReturnType() == result
            ? method : null;
      } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
        return null;
      }
    }

    private int mode() {
      if (convert == null || defaultTheme == null) return -1;
      try {
        boolean standard = (Boolean) defaultTheme.invoke(null);
        if (standard && uxEnabled == null) return -1;
        boolean ux = uxEnabled != null && (Boolean) uxEnabled.invoke(null);
        return (ux ? 1 : 0) | (standard ? 2 : 0);
      } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
        return -1;
      }
    }

    Bitmap render(Context context, Bitmap source, Bitmap template, int width, int height) {
      int mode = mode();
      if (mode < 0 || source == null) return null;
      try {
        Context app = context == null ? null : context.getApplicationContext();
        if (app == null) app = context;
        Bitmap input = source.copy(Bitmap.Config.ARGB_8888, true);
        if (input == null) return null;
        Bitmap styled = (Bitmap) convert.invoke(null, app, input, (mode & 1) != 0, (mode & 2) != 0);
        if (!usable(styled) || styled == input) return null;
        Bitmap result = Bitmap.createScaledBitmap(software(styled), width, height, true);
        return hasIconShape(result) ? result : null;
      } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
        return null;
      }
    }

    private static boolean usable(Bitmap bitmap) {
      return bitmap != null && !bitmap.isRecycled() && bitmap.getWidth() > 1
          && bitmap.getHeight() > 1 && bitmap.getWidth() <= 2048 && bitmap.getHeight() <= 2048;
    }

    private static Bitmap software(Bitmap bitmap) {
      return bitmap.getConfig() == Bitmap.Config.HARDWARE
          ? bitmap.copy(Bitmap.Config.ARGB_8888, false) : bitmap;
    }

    private static boolean hasIconShape(Bitmap bitmap) {
      if (!usable(bitmap)) return false;
      try {
        final int n = 48;
        Bitmap small = Bitmap.createScaledBitmap(software(bitmap), n, n, true);
        int[] pixels = new int[n * n];
        small.getPixels(pixels, 0, n, 0, 0, n, n);
        int left = n, top = n, right = -1, bottom = -1;
        boolean visible = false;
        for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) {
          int alpha = pixels[y * n + x] >>> 24;
          if (alpha != 0) visible = true;
          if (alpha >= 128) {
            left = Math.min(left, x); right = Math.max(right, x);
            top = Math.min(top, y); bottom = Math.max(bottom, y);
          }
        }
        if (!visible || right < left || bottom < top) return false;
        if (right - left < 4 || bottom - top < 4) return false;
        return !opaque(pixels, n, left + 1, top + 1)
            || !opaque(pixels, n, right - 1, top + 1)
            || !opaque(pixels, n, left + 1, bottom - 1)
            || !opaque(pixels, n, right - 1, bottom - 1);
      } catch (RuntimeException | LinkageError ignored) {
        return false;
      }
    }

    private static boolean opaque(int[] pixels, int stride, int x, int y) {
      return (pixels[y * stride + x] >>> 24) >= 128;
    }
  }

  private static final class Binding {
    final ComponentName component;
    final WeakReference<Object> drawable;
    Binding(ComponentName component, Object drawable) {
      this.component = component;
      this.drawable = new WeakReference<>(drawable);
    }
  }

  private final ThreadLocal<Binding> latest = new ThreadLocal<>();
  private final AtomicBoolean warned = new AtomicBoolean();
  private final Images images;
  final Class<?> infoClass;
  final ShortcutStyle style;
  private final Constructor<?> constructor;
  private final Field icon, color, flags, user, badge;
  private final Method newIcon;

  IconCallbacks(Images images, Class<?> infoClass) throws ReflectiveOperationException {
    this.images = images;
    this.infoClass = infoClass;
    style = new ShortcutStyle(infoClass.getClassLoader());
    constructor = infoClass.getConstructor(Bitmap.class, int.class);
    icon = infoClass.getField("icon");
    color = optionalField("color");
    flags = optionalField("flags");
    user = optionalField("mUserHandle");
    badge = optionalField("badgeInfo");
    Method m;
    try { m = infoClass.getMethod("newIcon", int.class, Context.class); }
    catch (NoSuchMethodException e) { m = null; }
    newIcon = m;
  }

  private Field optionalField(String name) {
    try { return infoClass.getField(name); } catch (NoSuchFieldException e) { return null; }
  }

  // Construct the base BitmapInfo, not a dynamic/theme subclass. Never mutate a
  // shared cache entry or copy its mMono/mWhiteShadowLayer from the original app.
  private Object replace(Object old, Pick image, Context context) throws ReflectiveOperationException {
    Bitmap source = (Bitmap) icon.get(old);
    Object copy = constructor.newInstance(image.fit(source, context, style), color != null ? color.getInt(old) : 0);
    if (flags != null) flags.set(copy, flags.get(old));
    if (user != null) user.set(copy, user.get(old));
    if (badge != null) badge.set(copy, badge.get(old));
    return copy;
  }

  Object load(Chain chain) throws Throwable {
    Object original = chain.proceed(); // propagate launcher exceptions, never execute it twice
    try {
      if (!infoClass.isInstance(original)) return original;
      List<Object> args = chain.getArgs();
      if (args == null || args.size() != 2 || !(args.get(0) instanceof Context)
          || !(args.get(1) instanceof LauncherActivityInfo)) return original;
      Context context = (Context) args.get(0);
      ComponentName target = ((LauncherActivityInfo) args.get(1)).getComponentName();
      if (target == null) return original;
      Pick image = images.get(context, target);
      if (image == null || image.bitmap.isRecycled()) return original;
       Object copy = replace(original, image, context);
      images.report(context, image, 2);
      return copy;
    } catch (Throwable t) { warn(t); return original; }
  }

  Object display(Chain chain) throws Throwable {
    latest.remove();
    Object original = chain.proceed();
    try {
      if (newIcon == null || original == null) return original;
      List<Object> args = chain.getArgs();
      if (args == null || args.size() != 2 || !(args.get(0) instanceof Integer)
          || !(args.get(1) instanceof Context)) return original;
      Context context = (Context) args.get(1);
      Object item = chain.getThisObject();
      if (item == null) return original;
      Class<?> type = item.getClass();
      if (type.getField("itemType").getInt(item) != 0) return original; // not shortcuts or widgets
      ComponentName target = (ComponentName) type.getMethod("getTargetComponent").invoke(item);
      if (target == null) return original;
      Pick image = images.get(context, target);
      if (image == null || image.bitmap.isRecycled()) return original;
      Object old = type.getField("bitmap").get(item);
      if (!infoClass.isInstance(old)) return original;
       Object fresh = replace(old, image, context);
      Object drawable = newIcon.invoke(fresh, args.get(0), context);
      if (!(drawable instanceof Drawable) || !newIcon.getReturnType().isInstance(drawable)) return original;
      boolean disabled = (Boolean) type.getMethod("isDisabled").invoke(item);
      newIcon.getReturnType().getMethod("setIsDisabled", boolean.class).invoke(drawable, disabled);
      images.report(context, image, 4);
      latest.set(new Binding(target, drawable));
      return drawable;
    } catch (Throwable t) { warn(t); return original; }
  }

  Object fancy(Chain chain) throws Throwable {
    Binding binding = latest.get();
    latest.remove();
    if (binding != null) {
      try {
        List<Object> args = chain.getArgs();
        if (args != null && args.size() == 3 && binding.component.equals(args.get(0))
            && args.get(1) != null && binding.drawable.get() == args.get(1)) return Boolean.FALSE;
      } catch (Throwable t) { warn(t); }
    }
    return chain.proceed();
  }

  Object morph(Chain chain) throws Throwable {
    Object original = chain.proceed();
    try {
      List<Object> args = chain.getArgs();
      if (args == null || args.size() != 3 || !(args.get(0) instanceof Context)
          || !(args.get(2) instanceof ComponentName)) return original;
      Context context = (Context) args.get(0);
      Pick image = images.get(context, (ComponentName) args.get(2));
      if (image == null || image.bitmap.isRecycled()) return original;
      Drawable bg = new BitmapDrawable(context.getResources(), image.bitmap);
      // AdaptiveIconDrawable extends layers by 25% on each side. Inset the
      // original square so the user's crop is not magnified a second time.
      Drawable adaptive = new AdaptiveIconDrawable(new InsetDrawable(bg, 1f / 6f), new ColorDrawable(0));
      images.report(context, image, 3);
      return adaptive;
    } catch (Throwable t) { warn(t); return original; }
  }

  private void warn(Throwable t) {
    if (warned.compareAndSet(false, true)) Log.w("EtaIconChanger", "1.4: keeping launcher icon", t);
  }
}
