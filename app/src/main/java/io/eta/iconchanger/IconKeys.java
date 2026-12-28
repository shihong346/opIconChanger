package io.eta.iconchanger;

import java.io.File;
import java.util.regex.Pattern;

final class IconKeys {
  private static final Pattern PACKAGE = Pattern.compile("[a-zA-Z0-9_]+(?:\\.[a-zA-Z0-9_]+)+");

  static boolean validPackage(String pkg) {
    return pkg != null && pkg.length() <= 255 && PACKAGE.matcher(pkg).matches();
  }

  static boolean validKey(String key) {
    if (key == null) return false;
    int slash = key.indexOf('/');
    if (slash < 0) return validPackage(key);
    return validPackage(key.substring(0, slash)) && slash + 1 < key.length()
        && key.indexOf('/', slash + 1) < 0;
  }

  static String packageOf(String key) {
    int slash = key.indexOf('/');
    return slash < 0 ? key : key.substring(0, slash);
  }

  static File readablePng(File dir, String pkg) {
    if (!validPackage(pkg)) return null;
    File f = new File(dir, pkg + ".png");
    return f.isFile() && f.canRead() && f.length() > 0 && f.length() <= 8L * 1024 * 1024 ? f : null;
  }
}
