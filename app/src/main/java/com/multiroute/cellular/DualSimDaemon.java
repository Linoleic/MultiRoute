package com.multiroute.cellular;

import android.content.Context;
import android.content.BroadcastReceiver;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.TelephonyNetworkSpecifier;
import android.os.Looper;
import android.os.Handler;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import java.lang.reflect.Method;
import java.util.List;

/** Root app_process entry point. A live callback holds the requested secondary network. */
public final class DualSimDaemon {
    // TelephonyIntents hidden framework broadcast; verified against this device's framework DEX.
    private static final String DEFAULT_DATA_CHANGED =
            "android.intent.action.ACTION_DEFAULT_DATA_SUBSCRIPTION_CHANGED";
    private static final String CARRIER_CONFIG_CHANGED =
            "android.telephony.action.CARRIER_CONFIG_CHANGED";
    private static final String EXTRA_SUBSCRIPTION_INDEX =
            "android.telephony.extra.SUBSCRIPTION_INDEX";
    private static final int CMD_STOP = 1;
    private static final int CMD_REARM = 2;
    private static final int REPLY_OK = 1;
    private static final int REPLY_ALREADY_ONLINE = 2;
    static final String REARM_PREFIX = "MULTIROUTE_DUALSIM_REARM=";
    static final String EFFECTIVE_MODE_PATH = "/data/adb/multiroute/dualsim_effective_mode";

    private static void writeEffectiveMode(int mode) {
        try {
            java.io.File dir = new java.io.File("/data/adb/multiroute");
            if (!dir.isDirectory()) {
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
            }
            java.io.File tmp = new java.io.File(dir, "dualsim_effective_mode.tmp");
            java.io.File target = new java.io.File(EFFECTIVE_MODE_PATH);
            String payload = android.os.Process.myPid() + ":" + mode + "\n";
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(tmp)) {
                out.write(payload.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.setReadable(true, true);
            //noinspection ResultOfMethodCallIgnored
            tmp.renameTo(target);
        } catch (Throwable t) {
            android.util.Log.w("MultiRouteDualSim", "Failed to write effective mode", t);
        }
    }

    private static void deleteEffectiveMode() {
        try {
            java.io.File target = new java.io.File(EFFECTIVE_MODE_PATH);
            if (target.exists()) {
                //noinspection ResultOfMethodCallIgnored
                target.delete();
            }
        } catch (Throwable ignored) { }
    }

    private static final class Session {
        final Context context;
        final ConnectivityManager cm;
        final boolean autoMode;
        boolean restricted;
        final java.util.function.BooleanSupplier prepareCompatMode;
        final Runnable restoreCompatMode;
        final Handler handler = new Handler(Looper.getMainLooper());
        final java.util.ArrayList<ConnectivityManager.NetworkCallback> callbacks = new java.util.ArrayList<>();
        final java.util.Set<Network> availableNetworks = new java.util.HashSet<>();
        int primary = -1, secondary = -1;
        int requestGeneration = 0;
        int refreshRetryAttempt = 0;
        int rearmAttempt = 0;
        int autoModeFailures = 0;
        boolean mode2EverSucceeded = false;
        boolean refreshRetryScheduled = false;
        boolean rearmScheduled = false;
        volatile boolean closed;
        final SubscriptionManager subscriptions;
        boolean subscriptionListenerRegistered, receiverRegistered, monitorRegistered;
        ConnectivityManager.NetworkCallback cellularMonitorCallback;
        final Runnable refreshTask = () -> refreshSubscriptions(false);
        final Runnable rearmTask = this::checkAndRearmIfOffline;
        final Runnable carrierConfigRearmTask = this::onCarrierConfigSettle;
        Runnable delayedSubmitTask;
        final SubscriptionManager.OnSubscriptionsChangedListener subscriptionListener =
                new SubscriptionManager.OnSubscriptionsChangedListener() {
                    @Override public void onSubscriptionsChanged() { scheduleRefresh(); }
                };
        final BroadcastReceiver defaultDataReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context ignored, Intent intent) {
                if (intent == null) return;
                String action = intent.getAction();
                if (DEFAULT_DATA_CHANGED.equals(action)) {
                    scheduleRefresh();
                } else if (CARRIER_CONFIG_CHANGED.equals(action)) {
                    onCarrierConfigChanged(intent);
                } else if (Intent.ACTION_USER_PRESENT.equals(action)) {
                    onUserPresent();
                }
            }
        };
        Session(
                Context context,
                ConnectivityManager cm,
                boolean autoMode,
                boolean initialRestricted,
                java.util.function.BooleanSupplier prepareCompatMode,
                Runnable restoreCompatMode) {
            this.context = context;
            this.cm = cm;
            this.autoMode = autoMode;
            this.restricted = initialRestricted;
            this.prepareCompatMode = prepareCompatMode;
            this.restoreCompatMode = restoreCompatMode;
            this.subscriptions = context.getSystemService(SubscriptionManager.class);
        }
        void close() {
            // Block delayed refreshes and network callbacks before releasing any resources.
            synchronized (callbacks) {
                closed = true;
                refreshRetryScheduled = false;
                rearmScheduled = false;
                handler.removeCallbacksAndMessages(null);
            }
            if (subscriptionListenerRegistered) {
                try { subscriptions.removeOnSubscriptionsChangedListener(subscriptionListener); }
                catch (Exception e) { android.util.Log.w("MultiRouteDualSim", "Listener cleanup failed", e); }
                subscriptionListenerRegistered = false;
            }
            if (receiverRegistered) {
                try { context.unregisterReceiver(defaultDataReceiver); }
                catch (Exception e) { android.util.Log.w("MultiRouteDualSim", "Receiver cleanup failed", e); }
                receiverRegistered = false;
            }
            if (monitorRegistered && cellularMonitorCallback != null) {
                try { cm.unregisterNetworkCallback(cellularMonitorCallback); }
                catch (Exception e) { android.util.Log.w("MultiRouteDualSim", "Cellular monitor cleanup failed", e); }
                monitorRegistered = false;
                cellularMonitorCallback = null;
            }
            releaseRequests();
        }
        void releaseRequests() {
            synchronized (callbacks) {
                requestGeneration++;
                availableNetworks.clear();
                handler.removeCallbacks(rearmTask);
                handler.removeCallbacks(carrierConfigRearmTask);
                if (delayedSubmitTask != null) {
                    handler.removeCallbacks(delayedSubmitTask);
                    delayedSubmitTask = null;
                }
                rearmScheduled = false;
                for (ConnectivityManager.NetworkCallback callback : callbacks) {
                    try { cm.unregisterNetworkCallback(callback); } catch (Exception ignored) { }
                }
                callbacks.clear();
            }
        }
        boolean hasSecondaryNetworkOnline(int targetSub) {
            return targetSub >= 0 && (!availableNetworks.isEmpty() ||
                    CellularInventory.hasActiveCellularInternetNetwork(cm, targetSub));
        }
        void onRequestAvailable(int generation, int targetSub, Network n) {
            if (closed || generation != requestGeneration || targetSub != secondary) return;
            availableNetworks.add(n);
            rearmAttempt = 0;
            autoModeFailures = 0;
            if (restricted) {
                mode2EverSucceeded = true;
            }
            handler.removeCallbacks(rearmTask);
            handler.removeCallbacks(carrierConfigRearmTask);
            rearmScheduled = false;
        }
        private boolean handleAutoModeFailure(String reason) {
            if (!autoMode) return false;
            autoModeFailures++;
            DualSimRetryPolicy.AutoModeTransition transition =
                    DualSimRetryPolicy.INSTANCE.nextAutoModeTransition(
                            autoMode, restricted, autoModeFailures, mode2EverSucceeded);
            if (transition == DualSimRetryPolicy.AutoModeTransition.SWITCH_TO_COMPAT) {
                if (!prepareCompatMode.getAsBoolean()) {
                    android.util.Log.w("MultiRouteDualSim",
                            "Auto mode fallback to compat (mode 1) could not set dualdata_status; continuing in request mode");
                    autoModeFailures = 0;
                    return false;
                }
                restricted = false;
                autoModeFailures = 0;
                rearmAttempt = 0;
                writeEffectiveMode(1);
                android.util.Log.i("MultiRouteDualSim",
                        "Auto mode switching from request (mode 2) to compat (mode 1): " + reason);
                refreshSubscriptions(true);
                return true;
            }
            if (transition == DualSimRetryPolicy.AutoModeTransition.SWITCH_TO_REQUEST) {
                restoreCompatMode.run();
                restricted = true;
                autoModeFailures = 0;
                rearmAttempt = 0;
                writeEffectiveMode(2);
                android.util.Log.i("MultiRouteDualSim",
                        "Auto mode reverting from compat (mode 1) to request (mode 2): " + reason);
                refreshSubscriptions(true);
                return true;
            }
            return false;
        }
        void onRequestLost(int generation, int targetSub, Network n) {
            if (closed || generation != requestGeneration || targetSub != secondary) return;
            availableNetworks.remove(n);
            if (availableNetworks.isEmpty() && !hasSecondaryNetworkOnline(targetSub)) {
                scheduleRearmIfNeeded();
            }
        }
        void onRequestUnavailable(int generation, int targetSub) {
            if (closed || generation != requestGeneration || targetSub != secondary) return;
            if (availableNetworks.isEmpty() && !hasSecondaryNetworkOnline(targetSub)) {
                if (handleAutoModeFailure("request_unavailable")) {
                    return;
                }
                scheduleRearmIfNeeded();
            }
        }
        void request(boolean mms) {
            final int targetSub = secondary;
            final int generation;
            synchronized (callbacks) {
                if (closed) return;
                generation = requestGeneration;
            }
            final String kind = mms ? "INTERNET+MMS" : "INTERNET";
            NetworkRequest.Builder builder = new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .setNetworkSpecifier(new TelephonyNetworkSpecifier.Builder().setSubscriptionId(targetSub).build());
            if (mms) builder.addCapability(NetworkCapabilities.NET_CAPABILITY_MMS);
            if (restricted) builder.removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED);
            ConnectivityManager.NetworkCallback callback = new ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(Network n) {
                    android.util.Log.i("MultiRouteDualSim", kind + " sub=" + targetSub + " available " + n);
                    handler.post(() -> onRequestAvailable(generation, targetSub, n));
                }
                @Override public void onLost(Network n) {
                    android.util.Log.i("MultiRouteDualSim", kind + " sub=" + targetSub + " lost " + n);
                    handler.post(() -> onRequestLost(generation, targetSub, n));
                }
                @Override public void onUnavailable() {
                    android.util.Log.w("MultiRouteDualSim", kind + " unavailable sub=" + targetSub);
                    handler.post(() -> onRequestUnavailable(generation, targetSub));
                }
            };
            synchronized (callbacks) {
                if (closed || generation != requestGeneration) return;
                android.util.Log.i("MultiRouteDualSim", "request " + kind + " sub=" + targetSub);
                cm.requestNetwork(builder.build(), callback);
                callbacks.add(callback);
            }
        }
        void scheduleRefresh() {
            // Both event sources run on our handler; coalesce bursts during a SIM transition.
            synchronized (callbacks) {
                if (closed) return;
                refreshRetryScheduled = false;
                handler.removeCallbacks(refreshTask);
                handler.postDelayed(refreshTask, 300);
            }
        }
        void scheduleRefreshRetry() {
            if (closed || refreshRetryScheduled) return;
            Long delayMs = DualSimRetryPolicy.INSTANCE.refreshRetryDelayMs(refreshRetryAttempt);
            if (delayMs == null) return;
            refreshRetryAttempt++;
            refreshRetryScheduled = true;
            android.util.Log.i("MultiRouteDualSim",
                    "Scheduling subscription refresh retry #" + refreshRetryAttempt + " in " + delayMs + "ms");
            handler.postDelayed(refreshTask, delayMs);
        }
        void scheduleRearmIfNeeded() {
            if (closed || secondary < 0 || rearmScheduled) return;
            Long delayMs = DualSimRetryPolicy.INSTANCE.rearmDelayMs(rearmAttempt);
            if (delayMs == null) return;
            scheduleRearmWithDelay(delayMs);
        }
        void scheduleRearmWithDelay(long delayMs) {
            if (closed || secondary < 0 || rearmScheduled) return;
            rearmScheduled = true;
            android.util.Log.i("MultiRouteDualSim",
                    "Scheduling offline rearm check for sub=" + secondary + " in " + delayMs + "ms");
            handler.postDelayed(rearmTask, delayMs);
        }
        void onCellularTopologyEvent(boolean isLost) {
            if (closed) return;
            int observedDefault = SubscriptionManager.getDefaultDataSubscriptionId();
            DualSimRetryPolicy.TopologyAction action = DualSimRetryPolicy.INSTANCE.shouldReactToCellularTopology(
                    primary,
                    observedDefault,
                    secondary,
                    isLost,
                    hasSecondaryNetworkOnline(secondary)
            );
            if (action == DualSimRetryPolicy.TopologyAction.REFRESH_SUBSCRIPTIONS) {
                android.util.Log.i("MultiRouteDualSim",
                        "Cellular topology detected default data change (" + primary + " -> " + observedDefault + "); refreshing subscriptions");
                refreshRetryAttempt = 0;
                rearmAttempt = 0;
                scheduleRefresh();
            } else if (action == DualSimRetryPolicy.TopologyAction.SCHEDULE_REARM) {
                android.util.Log.i("MultiRouteDualSim",
                        "Cellular network lost while secondary sub=" + secondary + " is offline; scheduling rearm");
                scheduleRearmIfNeeded();
            }
        }
        void start() {
            // Register before the initial read so a concurrent default-data change cannot be missed.
            subscriptions.addOnSubscriptionsChangedListener(command -> handler.post(command), subscriptionListener);
            subscriptionListenerRegistered = true;
            IntentFilter filter = new IntentFilter(DEFAULT_DATA_CHANGED);
            filter.addAction(CARRIER_CONFIG_CHANGED);
            filter.addAction(Intent.ACTION_USER_PRESENT);
            if (Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(defaultDataReceiver, filter, null, handler, Context.RECEIVER_EXPORTED);
            } else {
                context.registerReceiver(defaultDataReceiver, filter, null, handler);
            }
            receiverRegistered = true;
            try {
                NetworkRequest monitorRequest = new NetworkRequest.Builder()
                        .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                        .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
                        .build();
                cellularMonitorCallback = new ConnectivityManager.NetworkCallback() {
                    @Override public void onAvailable(Network n) {
                        handler.post(() -> onCellularTopologyEvent(false));
                    }
                    @Override public void onLost(Network n) {
                        handler.post(() -> onCellularTopologyEvent(true));
                    }
                };
                cm.registerNetworkCallback(monitorRequest, cellularMonitorCallback);
                monitorRegistered = true;
            } catch (Exception e) {
                android.util.Log.w("MultiRouteDualSim", "Failed to register cellular topology monitor", e);
                cellularMonitorCallback = null;
                monitorRegistered = false;
            }
            scheduleRefresh();
        }
        void refreshSubscriptions(boolean forceRearm) {
            if (closed) return;
            refreshRetryScheduled = false;
            try {
                int nextPrimary = SubscriptionManager.getDefaultDataSubscriptionId();
                List<SubscriptionInfo> subs = CellularInventory.activeSubscriptions(subscriptions);
                java.util.ArrayList<Integer> ids = new java.util.ArrayList<>();
                for (SubscriptionInfo sub : subs) ids.add(sub.getSubscriptionId());
                int nextSecondary = SubscriptionSelection.INSTANCE.secondary(nextPrimary, ids);
                if (!forceRearm && primary == nextPrimary && secondary == nextSecondary) {
                    if (secondary < 0) {
                        scheduleRefreshRetry();
                        return;
                    }
                    if (!callbacks.isEmpty()) {
                        if (DualSimRetryPolicy.INSTANCE.shouldRearmWhenTargetsUnchanged(
                                secondary, true, hasSecondaryNetworkOnline(secondary))) {
                            android.util.Log.i("MultiRouteDualSim",
                                    "Targets unchanged (secondary=" + secondary + ") but offline; scheduling rearm");
                            if (!rearmScheduled) {
                                rearmAttempt = 0;
                            }
                            scheduleRearmIfNeeded();
                        }
                        return;
                    }
                }
                boolean defaultDataChanged = primary >= 0 && nextPrimary >= 0 && primary != nextPrimary;
                boolean hadPreviousCallbacks = !callbacks.isEmpty();
                releaseRequests();
                primary = nextPrimary; secondary = nextSecondary;
                android.util.Log.i("MultiRouteDualSim",
                        (forceRearm ? "rearm " : "retarget ") + "primary=" + primary + " secondary=" + secondary);
                if (secondary >= 0) {
                    final int generation;
                    synchronized (callbacks) {
                        if (closed) return;
                        generation = requestGeneration;
                    }
                    if (DualSimRetryPolicy.INSTANCE.shouldDelayRearmSubmission(forceRearm, hadPreviousCallbacks)) {
                        delayedSubmitTask = () -> submitSecondaryRequests(generation, defaultDataChanged, forceRearm);
                        handler.postDelayed(delayedSubmitTask, DualSimRetryPolicy.REARM_TEARDOWN_SETTLE_MS);
                    } else {
                        submitSecondaryRequests(generation, defaultDataChanged, forceRearm);
                    }
                } else {
                    scheduleRefreshRetry();
                }
            } catch (Exception e) {
                android.util.Log.e("MultiRouteDualSim", "Subscription refresh failed", e);
                releaseRequests(); primary = -1; secondary = -1;
                scheduleRefreshRetry();
            }
        }
        void submitSecondaryRequests(int expectedGeneration, boolean defaultDataChanged, boolean forceRearm) {
            delayedSubmitTask = null;
            if (closed || secondary < 0) return;
            synchronized (callbacks) {
                if (closed || expectedGeneration != requestGeneration) return;
            }
            try {
                if (!restricted) {
                    prepareCompatMode.getAsBoolean();
                }
                // Submit independent requests immediately. A carrier may satisfy one or both
                // with the same bearer; one rejected variant must not cancel the other.
                boolean registered = false;
                Exception failure = null;
                for (boolean mms : new boolean[]{false, true}) {
                    try {
                        request(mms);
                        registered = true;
                    } catch (Exception e) {
                        failure = e;
                        android.util.Log.w("MultiRouteDualSim",
                                "Request variant failed mms=" + mms + " sub=" + secondary, e);
                    }
                }
                if (!registered) throw new IllegalStateException("Both network requests failed", failure);
                refreshRetryAttempt = 0;
                if (!forceRearm) {
                    rearmAttempt = 0;
                }
                Long checkDelayMs = DualSimRetryPolicy.INSTANCE.postRequestCheckDelayMs(
                        defaultDataChanged,
                        !availableNetworks.isEmpty(),
                        rearmAttempt
                );
                if (checkDelayMs != null) {
                    scheduleRearmWithDelay(checkDelayMs);
                }
            } catch (Exception e) {
                android.util.Log.e("MultiRouteDualSim", "Secondary request submission failed", e);
                releaseRequests(); primary = -1; secondary = -1;
                scheduleRefreshRetry();
            }
        }
        void onUserPresent() {
            if (closed) return;
            if (secondary < 0) {
                android.util.Log.i("MultiRouteDualSim", "User present while secondary unknown; refreshing subscriptions");
                refreshRetryAttempt = 0;
                scheduleRefresh();
            } else if (!hasSecondaryNetworkOnline(secondary)) {
                android.util.Log.i("MultiRouteDualSim",
                        "User present while secondary sub=" + secondary + " is offline; scheduling recovery check");
                rearmAttempt = 0;
                scheduleRearmWithDelay(1_000L);
            }
        }
        void checkAndRearmIfOffline() {
            rearmScheduled = false;
            if (closed || secondary < 0) return;
            if (hasSecondaryNetworkOnline(secondary)) {
                rearmAttempt = 0;
                autoModeFailures = 0;
                if (restricted) {
                    mode2EverSucceeded = true;
                }
                return;
            }
            if (handleAutoModeFailure("offline_check_timeout")) {
                return;
            }
            rearmAttempt++;
            android.util.Log.i("MultiRouteDualSim",
                    "Secondary sub=" + secondary + " still offline; re-arming requests (attempt " + rearmAttempt + ")");
            refreshSubscriptions(true);
        }
        void onCarrierConfigChanged(Intent intent) {
            if (closed) return;
            int changedSubId = intent.getIntExtra(
                    EXTRA_SUBSCRIPTION_INDEX, SubscriptionManager.INVALID_SUBSCRIPTION_ID);
            boolean online = hasSecondaryNetworkOnline(secondary);
            if (!DualSimRetryPolicy.INSTANCE.shouldReactToCarrierConfig(secondary, changedSubId, online)) return;
            if (secondary < 0) {
                refreshRetryAttempt = 0;
                scheduleRefresh();
            } else {
                handler.removeCallbacks(carrierConfigRearmTask);
                handler.postDelayed(carrierConfigRearmTask, DualSimRetryPolicy.CARRIER_CONFIG_DEBOUNCE_MS);
            }
        }
        void onCarrierConfigSettle() {
            if (closed || secondary < 0 || hasSecondaryNetworkOnline(secondary)) return;
            android.util.Log.i("MultiRouteDualSim",
                    "Carrier config updated while secondary sub=" + secondary + " is offline; re-arming requests");
            rearmAttempt = 0;
            refreshSubscriptions(true);
        }
        boolean rearmIfOffline() {
            if (closed) return false;
            if (secondary >= 0 && !callbacks.isEmpty() && hasSecondaryNetworkOnline(secondary)) {
                rearmAttempt = 0;
                return false;
            }
            if (autoMode && !restricted) {
                restoreCompatMode.run();
                restricted = true;
                autoModeFailures = 0;
                writeEffectiveMode(2);
                android.util.Log.i("MultiRouteDualSim",
                        "Control rearm reverting auto mode from compat (mode 1) to request (mode 2)");
            }
            android.util.Log.i("MultiRouteDualSim",
                    "Control rearm requested (primary=" + primary + ", secondary=" + secondary + ")");
            refreshRetryAttempt = 0;
            rearmAttempt = 0;
            refreshSubscriptions(true);
            return true;
        }

    }

    public static void main(String[] args) throws Exception {
        if (args.length == 2 && args[0].equals("stop")) {
            int pid = Integer.parseInt(args[1]);
            if (pid <= 0) throw new IllegalArgumentException("Invalid daemon PID");
            try (android.net.LocalSocket client = new android.net.LocalSocket()) {
                client.connect(new android.net.LocalSocketAddress("multiroute.dualsim." + pid));
                client.setSoTimeout(5000);
                if (client.getPeerCredentials().getUid() != 0) throw new SecurityException("Not our root daemon");
                client.getOutputStream().write(CMD_STOP);
                if (client.getInputStream().read() != REPLY_OK) throw new IllegalStateException("Cleanup not acknowledged");
            }
            return;
        }
        if (args.length == 2 && args[0].equals("rearm")) {
            int pid = Integer.parseInt(args[1]);
            if (pid <= 0) throw new IllegalArgumentException("Invalid daemon PID");
            try (android.net.LocalSocket client = new android.net.LocalSocket()) {
                client.connect(new android.net.LocalSocketAddress("multiroute.dualsim." + pid));
                client.setSoTimeout(5000);
                if (client.getPeerCredentials().getUid() != 0) throw new SecurityException("Not our root daemon");
                client.getOutputStream().write(CMD_REARM);
                int reply = client.getInputStream().read();
                if (reply == REPLY_OK) {
                    System.out.println(REARM_PREFIX + "REARMED");
                    return;
                }
                if (reply == REPLY_ALREADY_ONLINE) {
                    System.out.println(REARM_PREFIX + "ALREADY_ONLINE");
                    return;
                }
                throw new IllegalStateException("Rearm not acknowledged: " + reply);
            }
        }
        if (args.length != 1 || !(args[0].equals("1") || args[0].equals("2") || args[0].equals("3"))) {
            throw new IllegalArgumentException("Expected mode 1, 2 or 3");
        }
        final int requestedMode = Integer.parseInt(args[0]);
        final boolean autoMode = requestedMode == 3;
        final boolean initialRestricted = requestedMode != 1;
        Looper.prepareMainLooper();
        CellularInventory.initializeTelephony();
        Class<?> activityThread = Class.forName("android.app.ActivityThread");
        Object thread = activityThread.getMethod("systemMain").invoke(null);
        Context context = (Context) activityThread.getMethod("getSystemContext").invoke(thread);
        Class<?> properties = Class.forName("android.os.SystemProperties");
        Method get = properties.getMethod("get", String.class, String.class);
        Method set = properties.getMethod("set", String.class, String.class);
        String key = "ril.multisim.dualdata_status";
        // Preserve an unset/empty value too; inventing "2" changes devices without this property.
        String original = (String) get.invoke(null, key, "");
        final java.util.concurrent.atomic.AtomicBoolean compatPropertyApplied =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        java.util.function.BooleanSupplier prepareCompatMode = () -> {
            try {
                if (!"1".equals(get.invoke(null, key, ""))) {
                    set.invoke(null, key, "1");
                    compatPropertyApplied.set(true);
                }
                return true;
            } catch (Exception e) {
                android.util.Log.w("MultiRouteDualSim", "Cannot enable dual data property", e);
                return false;
            }
        };
        Runnable restoreCompatMode = () -> {
            try {
                if (compatPropertyApplied.compareAndSet(true, false) && "1".equals(get.invoke(null, key, ""))) {
                    set.invoke(null, key, original);
                }
            } catch (Exception e) {
                android.util.Log.w("MultiRouteDualSim", "Cannot restore dual data property", e);
            }
        };
        ConnectivityManager cm = context.getSystemService(ConnectivityManager.class);
        Session session = new Session(context, cm, autoMode, initialRestricted, prepareCompatMode, restoreCompatMode);
        Runnable cleanup = () -> {
            session.close();
            deleteEffectiveMode();
            try {
                if (compatPropertyApplied.get() && "1".equals(get.invoke(null, key, ""))) {
                    set.invoke(null, key, original);
                }
            } catch (Exception e) { throw new IllegalStateException("Cannot restore dual data property", e); }
        };
        Runtime.getRuntime().addShutdownHook(new Thread(cleanup));
        try (android.net.LocalServerSocket control = new android.net.LocalServerSocket(
                "multiroute.dualsim." + android.os.Process.myPid())) {
            Thread listener = new Thread(() -> {
                while (!session.closed) {
                    try (android.net.LocalSocket client = control.accept()) {
                        // The controller invokes the stop command as root. Reject other apps before reading.
                        if (client.getPeerCredentials().getUid() != 0) continue;
                        client.setSoTimeout(2000);
                        int command = client.getInputStream().read();
                        if (command == CMD_STOP) {
                            java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
                            session.handler.post(() -> {
                                try {
                                    // Serialize cleanup with subscription retargeting to prevent property re-enablement.
                                    cleanup.run();
                                    client.getOutputStream().write(REPLY_OK);
                                } catch (Exception e) {
                                    android.util.Log.e("MultiRouteDualSim", "Controlled cleanup failed", e);
                                } finally {
                                    done.countDown();
                                    session.handler.getLooper().quitSafely();
                                }
                            });
                            done.await(5, java.util.concurrent.TimeUnit.SECONDS);
                            return;
                        } else if (command == CMD_REARM) {
                            java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
                            session.handler.post(() -> {
                                try {
                                    boolean rearmed = session.rearmIfOffline();
                                    client.getOutputStream().write(rearmed ? REPLY_OK : REPLY_ALREADY_ONLINE);
                                } catch (Exception e) {
                                    android.util.Log.e("MultiRouteDualSim", "Controlled rearm failed", e);
                                } finally {
                                    done.countDown();
                                }
                            });
                            done.await(5, java.util.concurrent.TimeUnit.SECONDS);
                        }
                    } catch (Exception e) {
                        if (!session.closed) android.util.Log.w("MultiRouteDualSim", "Control request failed", e);
                    }
                }
            }, "MultiRouteDualSim-control");
            listener.setDaemon(true);
            listener.start();
            if (requestedMode == 1) {
                if (!prepareCompatMode.getAsBoolean()) {
                    throw new IllegalStateException("Cannot enable dual data");
                }
                writeEffectiveMode(1);
            } else {
                writeEffectiveMode(2);
            }
            session.start();
            Looper.loop();
        } finally {
            cleanup.run();
        }
    }
}
