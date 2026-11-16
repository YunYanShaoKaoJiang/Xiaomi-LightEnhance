package io.github.mangi.lightenhance;

import android.content.Context;
import android.os.Environment;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * 第一阶段：只读观测。
 *
 * 在 system_server 中 hook 灯光调用链，记录 id / color / flashMode / 时长 / 优先级，
 * 不改变任何行为。用于确定：
 *   1. 哪些灯 id 最终落到 aw21024
 *   2. 调用频率与来源
 *   3. MIUI 是否存在绕过 Java 层的路径
 */
public class LightObserver implements IXposedHookLoadPackage {

    private static final String PKG = "io.github.mangi.lightenhance";
    private static final String TAG = "LightObs";
    private static final long FLUSH_INTERVAL_MS = 400;
    private static final int MAX_LINES = 20000;

    private static File logFile;
    private static final StringBuilder BUF = new StringBuilder();
    private static long lastFlush = 0;
    private static final SimpleDateFormat TS =
            new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);
    private static int flushErrors = 0;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) {
        try {
            String pkg = lp == null ? null : lp.packageName;
            String proc = lp == null ? null : lp.processName;
            // 无条件留痕：无论后续是否匹配，都写一条到 LSPosed 日志和探针文件
            XposedBridge.log("LightObs: enter pkg=" + pkg + " proc=" + proc);
            probe("enter pkg=" + pkg + " proc=" + proc);

            if (!isSystemServer(pkg, proc)) return;

            logFile = resolveLogFile();
            write("=== observer start pkg=" + pkg + " proc=" + proc + " ===");

            hookLightImpl(lp);
            hookHyperLightImpl(lp);
            hookHalProxy(lp);

            write("=== hooks installed ===");
            XposedBridge.log("LightObs: hooks installed, log=" + logFile);
        } catch (Throwable t) {
            write("init failed: " + t);
            try {
                XposedBridge.log("LightObs: init failed " + t);
            } catch (Throwable ignored) {
            }
        }
    }

    /** system_server 在不同 LSPosed 版本里 packageName 可能是 android / system，进程名是 system_server */
    private static boolean isSystemServer(String pkg, String proc) {
        if ("android".equals(pkg) || "system".equals(pkg)) return true;
        return proc != null && proc.contains("system_server");
    }

    private static void probe(String text) {
        try {
            FileOutputStream fos = new FileOutputStream("/data/local/tmp/lightobs_probe.txt", true);
            try {
                fos.write((TS.format(new Date()) + " " + text + "\n").getBytes(StandardCharsets.UTF_8));
            } finally {
                fos.close();
            }
        } catch (Throwable ignored) {
        }
    }

    // ---------- 日志 ----------

    private static File resolveLogFile() {
        File dir = new File("/data/data/" + PKG + "/files");
        if (ensure(dir)) {
            return new File(dir, "light_obs.log");
        }
        File sys = new File("/data/system/light");
        if (ensure(sys)) {
            return new File(sys, "light_obs.log");
        }
        return new File("/data/local/tmp/light_obs.log");
    }

    private static boolean ensure(File dir) {
        try {
            if (!dir.exists()) dir.mkdirs();
            File probe = new File(dir, ".probe");
            FileOutputStream fos = new FileOutputStream(probe, false);
            fos.write('1');
            fos.close();
            probe.delete();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static void write(String line) {
        try {
            synchronized (BUF) {
                BUF.append(TS.format(new Date())).append(' ').append(line).append('\n');
                long now = System.currentTimeMillis();
                if (BUF.length() > 4096 || now - lastFlush > FLUSH_INTERVAL_MS) {
                    flushLocked();
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void flushLocked() {
        if (BUF.length() == 0 || logFile == null) return;
        lastFlush = System.currentTimeMillis();
        String data = BUF.toString();
        BUF.setLength(0);
        try {
            if (logFile.length() > MAX_LINES * 60L) {
                File old = new File(logFile.getPath() + ".1");
                if (old.exists()) old.delete();
                logFile.renameTo(old);
            }
            FileOutputStream fos = new FileOutputStream(logFile, true);
            try {
                fos.write(data.getBytes(StandardCharsets.UTF_8));
            } finally {
                fos.close();
            }
        } catch (IOException e) {
            if (flushErrors++ < 3) {
                try {
                    XposedBridge.log(TAG + ": flush failed " + e);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    // ---------- hook ----------

    /** com.android.server.lights.LightsService$LightImpl#setLightLocked */
    private void hookLightImpl(XC_LoadPackage.LoadPackageParam lp) {
        try {
            Class<?> c = lp.classLoader.loadClass("com.android.server.lights.LightsService$LightImpl");
            XposedBridge.hookAllMethods(c, "setLightLocked", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    record("LightsService", p, "mId");
                }
            });
            write("hooked LightsService$LightImpl");
        } catch (Throwable t) {
            write("hook LightsService failed: " + t);
        }
    }

    /** HyperLightsService$LightImpl#realSetLightLocked(priority,color,mode,onMS,offMS,brightnessMode) */
    private void hookHyperLightImpl(XC_LoadPackage.LoadPackageParam lp) {
        try {
            Class<?> c = lp.classLoader.loadClass("com.android.server.lights.HyperLightsService$LightImpl");
            XposedBridge.hookAllMethods(c, "realSetLightLocked", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    record("HyperLights", p, "mId");
                }
            });
            write("hooked HyperLightsService$LightImpl");
        } catch (Throwable t) {
            write("hook HyperLights failed: " + t);
        }
    }

    /** android.hardware.light.ILights$Stub$Proxy#setLightState(int id, HwLightState state) */
    private void hookHalProxy(XC_LoadPackage.LoadPackageParam lp) {
        try {
            Class<?> c = lp.classLoader.loadClass("android.hardware.light.ILights$Stub$Proxy");
            XposedBridge.hookAllMethods(c, "setLightState", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    try {
                        Object state = p.args != null && p.args.length > 1 ? p.args[1] : null;
                        String color = "?", mode = "?", on = "?", off = "?", bm = "?";
                        if (state != null) {
                            color = String.valueOf(getField(state, "color"));
                            mode = String.valueOf(getField(state, "flashMode"));
                            on = String.valueOf(getField(state, "onMS"));
                            off = String.valueOf(getField(state, "offMS"));
                            bm = String.valueOf(getField(state, "brightnessMode"));
                        }
                        write("HAL id=" + p.args[0] + " color=" + color + " mode=" + mode
                                + " on=" + on + " off=" + off + " bm=" + bm);
                    } catch (Throwable ignored) {
                    }
                }
            });
            write("hooked ILights$Stub$Proxy");
        } catch (Throwable t) {
            write("hook HAL proxy failed: " + t);
        }
    }

    // ---------- 工具 ----------

    private void record(String src, XC_MethodHook.MethodHookParam p, String idField) {
        try {
            int id = asInt(getField(p.thisObject, idField), -1);
            int prio = asInt(getField(p.thisObject, "mPriority"), -1);
            StringBuilder sb = new StringBuilder();
            sb.append(src).append(" id=").append(id);
            if (prio >= 0) sb.append(" prio=").append(prio);
            if (p.args != null) {
                for (int i = 0; i < p.args.length; i++) {
                    sb.append(' ').append(i).append('=').append(String.valueOf(p.args[i]));
                }
            }
            write(sb.toString());
        } catch (Throwable ignored) {
        }
    }

    private static Object getField(Object obj, String name) {
        if (obj == null) return null;
        Class<?> c = obj.getClass();
        while (c != null) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(obj);
            } catch (NoSuchFieldException e) {
                c = c.getSuperclass();
            } catch (Throwable t) {
                return null;
            }
        }
        return null;
    }

    private static int asInt(Object o, int def) {
        return o instanceof Integer ? (Integer) o : def;
    }
}
