package com.multiroute.hotspot;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.SparseIntArray;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Privileged root `app_process` bridge for SoftAP configuration and Tethering control.
 */
public final class HotspotBridge {

    private HotspotBridge() {}

    public static void main(String[] args) {
        if (args.length == 0) {
            System.err.println("ERR:missing_command");
            System.exit(1);
            return;
        }
        try {
            Looper.prepareMainLooper();
            Context context = getSystemContext();
            switch (args[0]) {
                case "get-config":
                    handleGetConfig(context);
                    break;
                case "set-config":
                    if (args.length < 2) {
                        System.err.println("ERR:missing_payload");
                        System.exit(1);
                        return;
                    }
                    handleSetConfig(context, args[1]);
                    break;
                case "start-tethering":
                    if (args.length < 2) {
                        System.err.println("ERR:missing_type");
                        System.exit(1);
                        return;
                    }
                    handleStartTethering(context, args[1]);
                    break;
                case "stop-tethering":
                    if (args.length < 2) {
                        System.err.println("ERR:missing_type");
                        System.exit(1);
                        return;
                    }
                    handleStopTethering(context, args[1]);
                    break;
                default:
                    System.err.println("ERR:unknown_command:" + args[0]);
                    System.exit(1);
                    return;
            }
            System.exit(0);
        } catch (Throwable t) {
            Throwable cause = t.getCause() != null ? t.getCause() : t;
            System.err.println("ERR:" + cause.getClass().getSimpleName() + ":" + cause.getMessage());
            System.exit(2);
        }
    }

    private static Context getSystemContext() throws Exception {
        Class<?> activityThread = Class.forName("android.app.ActivityThread");
        Object thread = activityThread.getMethod("systemMain").invoke(null);
        return (Context) activityThread.getMethod("getSystemContext").invoke(thread);
    }

    private static WifiManager requireWifiManager(Context context) {
        WifiManager wm = (WifiManager) context.getSystemService(Context.WIFI_SERVICE);
        if (wm == null) throw new IllegalStateException("WifiManager unavailable");
        return wm;
    }

    private static String extractSsid(Object config) {
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                Method getWifiSsid = config.getClass().getMethod("getWifiSsid");
                Object wifiSsid = getWifiSsid.invoke(config);
                if (wifiSsid != null) {
                    byte[] bytes = (byte[]) wifiSsid.getClass().getMethod("getBytes").invoke(wifiSsid);
                    if (bytes != null) {
                        return new String(bytes, StandardCharsets.UTF_8);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        try {
            Object raw = config.getClass().getMethod("getSsid").invoke(config);
            return raw != null ? raw.toString() : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static int[] extractBands(Object config) {
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                Object bandsObj = config.getClass().getMethod("getBands").invoke(config);
                if (bandsObj instanceof int[] && ((int[]) bandsObj).length > 0) {
                    return (int[]) bandsObj;
                }
            } catch (Throwable ignored) {
            }
        }
        try {
            int band = (Integer) config.getClass().getMethod("getBand").invoke(config);
            return new int[]{band};
        } catch (Throwable ignored) {
            return new int[]{1};
        }
    }

    private static JSONObject extractChannels(Object config) {
        JSONObject channelsJson = new JSONObject();
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                Object arrObj = config.getClass().getMethod("getChannels").invoke(config);
                if (arrObj instanceof SparseIntArray) {
                    SparseIntArray arr = (SparseIntArray) arrObj;
                    for (int i = 0; i < arr.size(); i++) {
                        int band = arr.keyAt(i);
                        int ch = arr.valueAt(i);
                        if (band > 0) {
                            channelsJson.put(String.valueOf(band), Math.max(0, ch));
                        }
                    }
                    if (channelsJson.length() > 0) {
                        return channelsJson;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        try {
            int band = (Integer) config.getClass().getMethod("getBand").invoke(config);
            int channel = (Integer) config.getClass().getMethod("getChannel").invoke(config);
            if (band > 0) {
                channelsJson.put(String.valueOf(band), Math.max(0, channel));
            }
        } catch (Throwable ignored) {
        }
        return channelsJson;
    }

    private static void handleGetConfig(Context context) throws Exception {
        WifiManager wm = requireWifiManager(context);
        Object config = wm.getClass().getMethod("getSoftApConfiguration").invoke(wm);
        if (config == null) {
            throw new IllegalStateException("getSoftApConfiguration returned null");
        }
        JSONObject json = new JSONObject();
        json.put("ssid", extractSsid(config));
        Object passphrase = invokeOrNull(config, "getPassphrase");
        json.put("passphrase", passphrase != null ? passphrase.toString() : "");
        json.put("securityType", invokeInt(config, "getSecurityType", 1));
        JSONArray bandsJson = new JSONArray();
        for (int band : extractBands(config)) {
            bandsJson.put(band);
        }
        json.put("bands", bandsJson);
        json.put("channels", extractChannels(config));
        json.put("hiddenSsid", invokeBoolean(config, "isHiddenSsid", false));
        json.put("autoShutdownEnabled", invokeBoolean(config, "isAutoShutdownEnabled", true));
        json.put("shutdownTimeoutMillis", invokeLong(config, "getShutdownTimeoutMillis", -1L));
        json.put("maxNumberOfClients", invokeInt(config, "getMaxNumberOfClients", 0));
        System.out.println(json.toString());
    }

    private static void handleSetConfig(Context context, String base64Payload) throws Exception {
        byte[] rawBytes = Base64.decode(base64Payload, Base64.DEFAULT);
        JSONObject json = new JSONObject(new String(rawBytes, StandardCharsets.UTF_8));
        WifiManager wm = requireWifiManager(context);
        Object existing = wm.getClass().getMethod("getSoftApConfiguration").invoke(wm);
        Class<?> softApClass = Class.forName("android.net.wifi.SoftApConfiguration");
        Class<?> builderClass = Class.forName("android.net.wifi.SoftApConfiguration$Builder");
        Object builder = existing != null
                ? builderClass.getConstructor(softApClass).newInstance(existing)
                : builderClass.getConstructor().newInstance();

        if (json.has("ssid")) {
            String ssid = json.getString("ssid");
            boolean applied = false;
            if (Build.VERSION.SDK_INT >= 33) {
                try {
                    Class<?> wifiSsidClass = Class.forName("android.net.wifi.WifiSsid");
                    Object wifiSsid = wifiSsidClass.getMethod("fromBytes", byte[].class)
                            .invoke(null, (Object) ssid.getBytes(StandardCharsets.UTF_8));
                    builderClass.getMethod("setWifiSsid", wifiSsidClass).invoke(builder, wifiSsid);
                    applied = true;
                } catch (Throwable ignored) {
                }
            }
            if (!applied) {
                builderClass.getMethod("setSsid", String.class).invoke(builder, ssid);
            }
        }

        if (json.has("securityType") || json.has("passphrase")) {
            int securityType = json.optInt("securityType", existing != null ? invokeInt(existing, "getSecurityType", 1) : 1);
            String passphrase = securityType == 0 ? null : json.optString("passphrase", "");
            builderClass.getMethod("setPassphrase", String.class, int.class).invoke(builder, passphrase, securityType);
        }

        boolean appliedChannels = false;
        if (json.has("channels")) {
            JSONObject channelsObj = json.optJSONObject("channels");
            if (channelsObj != null && channelsObj.length() > 0) {
                SparseIntArray channelsArr = new SparseIntArray();
                boolean hasExplicitChannel = false;
                Iterator<String> keys = channelsObj.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    try {
                        int band = Integer.parseInt(key);
                        int ch = channelsObj.optInt(key, 0);
                        if (band > 0 && ch >= 0) {
                            channelsArr.put(band, ch);
                            if (ch > 0) {
                                hasExplicitChannel = true;
                            }
                        }
                    } catch (NumberFormatException ignored) {
                    }
                }
                if (hasExplicitChannel && channelsArr.size() > 0) {
                    if (Build.VERSION.SDK_INT >= 31) {
                        try {
                            builderClass.getMethod("setChannels", SparseIntArray.class)
                                    .invoke(builder, channelsArr);
                            appliedChannels = true;
                        } catch (Throwable ignored) {
                        }
                    }
                    if (!appliedChannels && channelsArr.size() == 1) {
                        try {
                            // API 30 signature: setChannel(int channel, int band)
                            builderClass.getMethod("setChannel", int.class, int.class)
                                    .invoke(builder, channelsArr.valueAt(0), channelsArr.keyAt(0));
                            appliedChannels = true;
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }
        }

        // Calling setBands/setBand resets configured channels to 0 on Android.
        if (!appliedChannels && json.has("bands")) {
            JSONArray bandsArr = json.getJSONArray("bands");
            if (bandsArr.length() > 0) {
                int[] bands = new int[bandsArr.length()];
                for (int i = 0; i < bandsArr.length(); i++) {
                    bands[i] = bandsArr.getInt(i);
                }
                boolean applied = false;
                if (Build.VERSION.SDK_INT >= 31) {
                    try {
                        builderClass.getMethod("setBands", int[].class).invoke(builder, (Object) bands);
                        applied = true;
                    } catch (Throwable ignored) {
                    }
                }
                if (!applied) {
                    builderClass.getMethod("setBand", int.class).invoke(builder, bands[0]);
                }
            }
        }

        if (json.has("hiddenSsid")) {
            builderClass.getMethod("setHiddenSsid", boolean.class).invoke(builder, json.getBoolean("hiddenSsid"));
        }
        if (json.has("autoShutdownEnabled")) {
            builderClass.getMethod("setAutoShutdownEnabled", boolean.class)
                    .invoke(builder, json.getBoolean("autoShutdownEnabled"));
        }
        if (json.has("shutdownTimeoutMillis")) {
            long timeoutMillis = json.getLong("shutdownTimeoutMillis");
            if (timeoutMillis <= 0L) {
                long defaultTimeout = Build.VERSION.SDK_INT >= 31 ? -1L : 0L;
                try {
                    defaultTimeout = softApClass.getField("DEFAULT_TIMEOUT").getLong(null);
                } catch (Throwable ignored) {
                }
                timeoutMillis = defaultTimeout;
            }
            try {
                builderClass.getMethod("setShutdownTimeoutMillis", long.class)
                        .invoke(builder, timeoutMillis);
            } catch (NoSuchMethodException ignored) {
            }
        }
        if (json.has("maxNumberOfClients")) {
            int maxClients = json.getInt("maxNumberOfClients");
            if (maxClients >= 0) {
                try {
                    builderClass.getMethod("setMaxNumberOfClients", int.class).invoke(builder, maxClients);
                } catch (Throwable ignored) {
                }
            }
        }

        Object updated = builderClass.getMethod("build").invoke(builder);
        Object res = wm.getClass().getMethod("setSoftApConfiguration", softApClass).invoke(wm, updated);
        if (!Boolean.TRUE.equals(res)) {
            System.err.println("ERR:setSoftApConfiguration_returned_false");
            System.exit(3);
            return;
        }
        System.out.println("OK");
    }

    private static int parseTetherType(String wireName) {
        switch (wireName) {
            case "wifi":
                return 0;
            case "usb":
                return 1;
            case "bluetooth":
                return 2;
            case "ethernet":
                return 5;
            default:
                throw new IllegalArgumentException("Unsupported tether type: " + wireName);
        }
    }

    private static void handleStartTethering(Context context, String typeName) throws Exception {
        int type = parseTetherType(typeName);
        Object tm = context.getSystemService("tethering");
        if (tm != null) {
            if (startViaTetheringManager(tm, type)) {
                System.out.println("OK");
                return;
            }
        }
        ConnectivityManager cm = context.getSystemService(ConnectivityManager.class);
        if (cm == null) {
            throw new IllegalStateException("Neither TetheringManager nor ConnectivityManager available");
        }
        startViaConnectivityManager(cm, type);
        System.out.println("OK");
    }

    private static boolean startViaTetheringManager(Object tm, int type) throws Exception {
        Class<?> tmClass = tm.getClass();
        Class<?> reqBuilderClass = Class.forName("android.net.TetheringManager$TetheringRequest$Builder");
        Object reqBuilder = reqBuilderClass.getConstructor(int.class).newInstance(type);
        try {
            reqBuilderClass.getMethod("setShouldShowEntitlementUi", boolean.class).invoke(reqBuilder, false);
        } catch (Throwable ignored) {
        }
        try {
            reqBuilderClass.getMethod("setExemptFromEntitlementCheck", boolean.class).invoke(reqBuilder, true);
        } catch (Throwable ignored) {
        }
        Object request = reqBuilderClass.getMethod("build").invoke(reqBuilder);

        Class<?> reqClass = Class.forName("android.net.TetheringManager$TetheringRequest");
        Class<?> callbackInterface = Class.forName("android.net.TetheringManager$StartTetheringCallback");
        CountDownLatch latch = new CountDownLatch(1);
        AtomicInteger errorCode = new AtomicInteger(0);
        AtomicReference<Boolean> started = new AtomicReference<>(false);

        Object callbackProxy = Proxy.newProxyInstance(
                callbackInterface.getClassLoader(),
                new Class<?>[]{callbackInterface},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("onTetheringStarted".equals(name)) {
                        started.set(true);
                        latch.countDown();
                    } else if ("onTetheringFailed".equals(name)) {
                        if (args != null && args.length > 0 && args[0] instanceof Integer) {
                            errorCode.set((Integer) args[0]);
                        } else {
                            errorCode.set(-1);
                        }
                        latch.countDown();
                    }
                    return null;
                }
        );

        Method startMethod = tmClass.getMethod("startTethering", reqClass, Executor.class, callbackInterface);
        Executor directExecutor = Runnable::run;
        startMethod.invoke(tm, request, directExecutor, callbackProxy);
        if (!latch.await(8, TimeUnit.SECONDS)) {
            throw new IllegalStateException("startTethering_timeout");
        }
        if (!Boolean.TRUE.equals(started.get())) {
            throw new IllegalStateException("tethering_failed_code_" + errorCode.get());
        }
        return true;
    }

    private static void startViaConnectivityManager(ConnectivityManager cm, int type) throws Exception {
        Class<?> cmClass = cm.getClass();
        Class<?> callbackClass = Class.forName("android.net.ConnectivityManager$OnStartTetheringCallback");
        // Fallback when TetheringManager is unavailable (older Android builds).
        // Cannot use Proxy on abstract class directly; invoke ConnectivityManager.startTethering if present.
        Method method = cmClass.getMethod("startTethering", int.class, boolean.class, callbackClass, Handler.class);
        method.invoke(cm, type, false, null, new Handler(Looper.getMainLooper()));
        Thread.sleep(600);
    }

    private static void handleStopTethering(Context context, String typeName) throws Exception {
        int type = parseTetherType(typeName);
        Object tm = context.getSystemService("tethering");
        if (tm != null) {
            try {
                tm.getClass().getMethod("stopTethering", int.class).invoke(tm, type);
                Thread.sleep(300);
                System.out.println("OK");
                return;
            } catch (NoSuchMethodException ignored) {
            }
        }
        ConnectivityManager cm = context.getSystemService(ConnectivityManager.class);
        if (cm == null) {
            throw new IllegalStateException("Neither TetheringManager nor ConnectivityManager available");
        }
        cm.getClass().getMethod("stopTethering", int.class).invoke(cm, type);
        Thread.sleep(300);
        System.out.println("OK");
    }

    private static Object invokeOrNull(Object target, String methodName) {
        try {
            return target.getClass().getMethod(methodName).invoke(target);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int invokeInt(Object target, String methodName, int fallback) {
        try {
            Object val = target.getClass().getMethod(methodName).invoke(target);
            return val instanceof Integer ? (Integer) val : fallback;
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static long invokeLong(Object target, String methodName, long fallback) {
        try {
            Object val = target.getClass().getMethod(methodName).invoke(target);
            return val instanceof Long ? (Long) val : fallback;
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static boolean invokeBoolean(Object target, String methodName, boolean fallback) {
        try {
            Object val = target.getClass().getMethod(methodName).invoke(target);
            return val instanceof Boolean ? (Boolean) val : fallback;
        } catch (Throwable ignored) {
            return fallback;
        }
    }
}
