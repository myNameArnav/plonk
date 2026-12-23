package app.plonk.tv;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

/** Announces the receiver on the local network, again whenever the network changes. */
final class Discovery {
  private static final long RETRY_MS = 10_000;

  private final NsdManager nsd;
  private final ConnectivityManager networks;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final Runnable announce = this::announce, changed;
  private final String name, fingerprint;
  private final int port;
  private NsdManager.RegistrationListener current;
  private boolean online;

  private final ConnectivityManager.NetworkCallback watcher = new ConnectivityManager.NetworkCallback() {
    @Override public void onAvailable(Network n) { main.post(() -> online(true)); }
    @Override public void onLost(Network n) { main.post(() -> online(false)); }
  };

  /** @param changed runs when the TV goes on or off the network */
  Discovery(Context context, String name, String fingerprint, int port, Runnable changed) {
    nsd = context.getSystemService(NsdManager.class);
    networks = context.getSystemService(ConnectivityManager.class);
    this.name = name;
    this.fingerprint = fingerprint;
    this.port = port;
    this.changed = changed;
    networks.registerDefaultNetworkCallback(watcher);
  }

  boolean online() { return online; }

  private void online(boolean now) {
    online = now;
    main.removeCallbacks(announce);
    withdraw();
    // Leaving time for the old announcement to go, so the new one keeps its name.
    if (now) main.postDelayed(announce, 1000);
    changed.run();
  }

  private void announce() {
    NsdServiceInfo info = new NsdServiceInfo();
    info.setServiceName(name);
    info.setServiceType("_fcast._tcp");
    info.setPort(port);
    info.setAttribute("v", "4");
    info.setAttribute("fp", fingerprint);
    current = new NsdManager.RegistrationListener() {
      @Override public void onServiceRegistered(NsdServiceInfo i) { Log.i(ReceiverService.TAG, "announced as " + i.getServiceName()); }
      @Override public void onRegistrationFailed(NsdServiceInfo i, int error) {
        Log.w(ReceiverService.TAG, "announcing failed: " + error);
        main.post(() -> {
          if (current != this) return;
          current = null;
          main.postDelayed(announce, RETRY_MS);
        });
      }
      @Override public void onServiceUnregistered(NsdServiceInfo i) { }
      @Override public void onUnregistrationFailed(NsdServiceInfo i, int error) { }
    };
    nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, current);
  }

  private void withdraw() {
    if (current == null) return;
    try {
      nsd.unregisterService(current);
    } catch (IllegalArgumentException alreadyGone) {
      // The network took it down first.
    }
    current = null;
  }

  void stop() {
    networks.unregisterNetworkCallback(watcher);
    main.removeCallbacks(announce);
    withdraw();
  }
}
