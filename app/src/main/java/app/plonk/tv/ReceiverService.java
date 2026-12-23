package app.plonk.tv;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import app.plonk.tv.fcast.Access;
import app.plonk.tv.fcast.Identity;
import app.plonk.tv.fcast.Messages;
import app.plonk.tv.fcast.Receiver;
import app.plonk.tv.fcast.Sender;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.security.GeneralSecurityException;
import java.util.LinkedHashSet;
import java.util.Set;
import javax.net.ssl.SSLContext;
import org.conscrypt.Conscrypt;

/** Keeps the receiver running, whatever is on screen. */
public class ReceiverService extends Service implements Receiver.Approval {
  static final String TAG = "Plonk";
  private static final long ASK_MS = 60_000, PORT_RETRY_MS = 10_000, TIDY_MS = 10_000;

  enum Status { STARTING, READY, OFFLINE, PORT_TAKEN, FAILED }

  /** The running service. Everything runs in one process, on the main thread. */
  static ReceiverService running;
  static Runnable onChange;

  final Set<Sender> asking = new LinkedHashSet<>();
  Access access;
  Playback playback;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final Runnable tidy = this::tidy;
  private Status status = Status.STARTING;
  private Receiver receiver;
  private Discovery discovery;
  private Identity identity;
  private SSLContext tls;

  static void start(Context c) {
    c.startForegroundService(new Intent(c, ReceiverService.class));
  }

  static String deviceName(Context c) {
    String name = Settings.Global.getString(c.getContentResolver(), Settings.Global.DEVICE_NAME);
    return name == null || name.trim().isEmpty() ? Build.MODEL : name.trim();
  }

  @Override public IBinder onBind(Intent i) { return null; }

  @Override public int onStartCommand(Intent i, int flags, int id) { return START_STICKY; }

  @Override public void onCreate() {
    running = this;
    getSystemService(NotificationManager.class).createNotificationChannel(
        new NotificationChannel("receiver", getString(R.string.channel), NotificationManager.IMPORTANCE_LOW));
    startForeground(1, new Notification.Builder(this, "receiver").setSmallIcon(R.drawable.play)
        .setContentTitle(getString(R.string.ready))
        .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, HomeActivity.class), PendingIntent.FLAG_IMMUTABLE)).build());

    SharedPreferences prefs = getSharedPreferences("receiver", MODE_PRIVATE);
    access = new Access(prefs.getString("senders", null), s -> prefs.edit().putString("senders", s).apply());
    playback = new Playback(this);
    // Making the key and loading the TLS library can take a while on a TV.
    new Thread(() -> {
      try {
        Identity made = Identity.in(getFilesDir());
        // Android has TLS 1.3 only from version 10, so the app brings its own.
        SSLContext context = made.context(Conscrypt.newProvider());
        main.post(() -> {
          identity = made;
          tls = context;
          listen();
        });
      } catch (GeneralSecurityException | IOException | RuntimeException e) {
        Log.e(TAG, "TLS setup failed", e);
        main.post(() -> set(Status.FAILED));
      }
    }, "setup").start();
  }

  private void listen() {
    if (running != this) return;
    Messages.Capabilities can = Capabilities.of(this);
    Receiver r = new Receiver(tls, main::post, access, playback, this,
        () -> Messages.introduction(deviceName(this), getString(R.string.app_name), BuildConfig.VERSION_NAME, can),
        m -> Log.i(TAG, m));
    new Thread(() -> {
      try {
        // IPv4 only. Behind a home router that keeps the port off the internet, and a device's
        // IPv6 address changes too often to remember it by.
        r.start(new InetSocketAddress(InetAddress.getByAddress(new byte[4]), Receiver.PORT));
        main.post(() -> listening(r));
      } catch (IOException e) {
        Log.w(TAG, "can't listen: " + e);
        main.post(() -> {
          r.stop();
          set(Status.PORT_TAKEN);
          main.postDelayed(this::listen, PORT_RETRY_MS);
        });
      }
    }, "listen").start();
  }

  private void listening(Receiver r) {
    if (running != this) {
      r.stop();
      return;
    }
    receiver = r;
    playback.receiver = r;
    try {
      discovery = new Discovery(this, deviceName(this), identity.fingerprint(), Receiver.PORT, this::networkChanged);
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
    networkChanged();
  }

  private void networkChanged() {
    set(discovery != null && discovery.online() ? Status.READY : Status.OFFLINE);
  }

  private void set(Status s) {
    status = s;
    Log.i(TAG, "status " + s);
    changed();
  }

  private void changed() { if (onChange != null) onChange.run(); }

  Status status() { return status; }

  @Override public void onDestroy() {
    running = null;
    main.removeCallbacksAndMessages(null);
    playback.stop();
    if (discovery != null) discovery.stop();
    if (receiver != null) receiver.stop();
    changed();
  }

  // Approval

  @Override public void ask(Sender s) {
    asking.add(s);
    main.postAtTime(() -> { if (asking.contains(s)) answer(s, Receiver.Answer.NOT_NOW); }, s, SystemClock.uptimeMillis() + ASK_MS);
    show(ApprovalActivity.class);
    changed();
  }

  @Override public void withdraw(Sender s) {
    main.removeCallbacksAndMessages(s);
    asking.remove(s);
    changed();
  }

  void answer(Sender s, Receiver.Answer answer) {
    withdraw(s);
    receiver.answer(s, answer);
    changed();
  }

  void forget(Sender s) {
    receiver.forget(s);
    changed();
  }

  /** A screen went away. */
  static void tidySoon() {
    if (running == null) return;
    running.main.removeCallbacks(running.tidy);
    running.main.postDelayed(running.tidy, TIDY_MS);
  }

  /** Android frees memory when an app needs more. One that now only waits never does, and would keep what its last film used for days. */
  private void tidy() { if (playback.exo == null) Runtime.getRuntime().gc(); }

  /** Opens a screen from the background, waking the TV if it sleeps. */
  // The deprecated wake lock is the only thing that wakes the TV from a service.
  @SuppressWarnings("deprecation") @SuppressLint("WakelockTimeout")
  void show(Class<? extends Activity> screen) {
    PowerManager power = getSystemService(PowerManager.class);
    power.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP, "plonk:show").acquire(10_000);
    startActivity(new Intent(this, screen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
  }
}
