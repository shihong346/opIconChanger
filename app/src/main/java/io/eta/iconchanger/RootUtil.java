package io.eta.iconchanger;

import java.io.BufferedReader;
import java.io.InputStreamReader;

final class RootUtil {
  static final class Result {
    final boolean ok;
    final String output;
    Result(boolean ok, String output) { this.ok = ok; this.output = output; }
  }

  private RootUtil() { }

  static Result exec(String command) {
    Process process = null;
    try {
      process = new ProcessBuilder("su", "-c", command).redirectErrorStream(true).start();
      StringBuilder out = new StringBuilder();
      try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
        String line;
        while ((line = reader.readLine()) != null) out.append(line).append('\n');
      }
      int code = process.waitFor();
      return new Result(code == 0, out.toString().trim());
    } catch (Throwable t) {
      return new Result(false, t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage());
    } finally {
      if (process != null) process.destroy();
    }
  }

  static Result checkRoot() {
    Result r = exec("id");
    return new Result(r.ok && r.output.contains("uid=0"), r.output);
  }

  private static String quote(String s) {
    return "'" + s.replace("'", "'\\''") + "'";
  }

  private static FileTargets targets(String pkg) {
    String dir = "/data/oplus/uxicons/choose";
    return new FileTargets(dir + "/" + pkg + ".png", dir + "/" + pkg + ".cfg");
  }

  private static final class FileTargets {
    final String png, cfg;
    FileTargets(String png, String cfg) { this.png = png; this.cfg = cfg; }
  }

  static Result writeIcon(String pkg, String sourcePng) {
    if (!IconKeys.validPackage(pkg)) return new Result(false, "Invalid package");
    FileTargets t = targets(pkg);
    String marker = "/data/oplus/uxicons/choose/eta_refresh.txt";
    String cmd = "mkdir -p " + quote("/data/oplus/uxicons/choose") +
        " && cp " + quote(sourcePng) + " " + quote(t.png) +
        " && chmod 644 " + quote(t.png) +
        " && rm -f " + quote(t.cfg) +
        " && echo " + quote(pkg) + " >> " + quote(marker) +
        " && chmod 644 " + quote(marker);
    return exec(cmd);
  }

  static Result clearIcon(String pkg) {
    if (!IconKeys.validPackage(pkg)) return new Result(false, "Invalid package");
    FileTargets t = targets(pkg);
    String marker = "/data/oplus/uxicons/choose/eta_refresh.txt";
    return exec("rm -f " + quote(t.png) + " " + quote(t.cfg) +
        " && echo " + quote(pkg) + " >> " + quote(marker) +
        " && chmod 644 " + quote(marker));
  }

  /** Restart only the launcher this module supports. */
  static Result restartLauncher() {
    String cmd = "am force-stop com.android.launcher && " +
        "sleep 0.6; " +
        "am start -a android.intent.action.MAIN -c android.intent.category.HOME >/dev/null 2>&1";
    return exec(cmd);
  }
}
