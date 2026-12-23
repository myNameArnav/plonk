package app.plonk.tv.fcast;

import FCast.V4.AddSubtitleSource;
import FCast.V4.ChangeTrack;
import FCast.V4.DeviceInfo;
import FCast.V4.ErrorKind;
import FCast.V4.Load;
import FCast.V4.MediaTrackType;
import FCast.V4.Message;
import FCast.V4.Packet;
import FCast.V4.PlaybackState;
import FCast.V4.PlaybackStateChanged;
import FCast.V4.ProgressChanged;
import FCast.V4.QueueIndex;
import FCast.V4.QueueInsert;
import FCast.V4.QueueItemSelected;
import FCast.V4.QueuePosition;
import FCast.V4.QueueRemove;
import FCast.V4.SenderIntroduction;
import FCast.V4.SetProgressUpdateInterval;
import FCast.V4.SpeedChanged;
import FCast.V4.VolumeChanged;
import com.google.flatbuffers.Table;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javax.net.ssl.SSLContext;

/**
 * An FCast v4 receiver. It accepts senders, checks that they may control the player and passes on
 * what they ask for. FCast proves to the sender which TV it reached but not the other way round,
 * so a sender this TV hasn't seen before waits until someone allows it on screen.
 *
 * <p>Public methods must be called on the main executor, except where noted.
 */
public final class Receiver {
  public static final int PORT = 46899;
  private static final int MAX_CONNECTIONS = 16, MAX_PER_ADDRESS = 6, MAX_ASKING = 4, MAX_HELD = 32;

  /** Asks the person at the TV about a sender. They answer through {@link #answer}. */
  public interface Approval {
    void ask(Sender sender);
    void withdraw(Sender sender);
  }

  public enum Answer { ALLOW, NOT_NOW, BLOCK }

  private interface Request { void run() throws Refused; }

  /** What a sender asked for before it was allowed. */
  private static final class Held {
    final Connection from;
    final long number;
    final List<Runnable> requests = new ArrayList<>();

    Held(Connection from, long number) {
      this.from = from;
      this.number = number;
    }
  }

  private final SSLContext tls;
  private final Executor main;
  private final Access access;
  private final Player player;
  private final Approval approval;
  private final Supplier<byte[]> introduction;
  private final Consumer<String> log;
  private final Set<Connection> connections = ConcurrentHashMap.newKeySet();
  private final Map<Sender, Held> held = new LinkedHashMap<>();
  private final ScheduledExecutorService ticker = Executors.newSingleThreadScheduledExecutor();
  private ScheduledFuture<?> checks;
  private volatile ServerSocket server;
  private Connection loadedBy;
  private long loadNumber;

  /** @param introduction builds the ReceiverIntroduction; called off the main executor */
  public Receiver(SSLContext tls, Executor main, Access access, Player player, Approval approval,
      Supplier<byte[]> introduction, Consumer<String> log) {
    this.tls = tls;
    this.main = main;
    this.access = access;
    this.player = player;
    this.approval = approval;
    this.introduction = introduction;
    this.log = log;
  }

  /** Starts listening. Fails if another app has the port. Any thread. */
  public void start(InetSocketAddress at) throws IOException {
    ServerSocket s = new ServerSocket();
    s.setReuseAddress(true);
    try {
      s.bind(at);
    } catch (IOException e) {
      s.close();
      throw e;
    }
    server = s;
    new Thread(this::accept, "fcast-accept").start();
  }

  /** Starts checking on senders with the first one and stops after the last, so that waiting for one costs nothing. */
  private synchronized void opened(Connection c) {
    connections.add(c);
    if (checks == null && !ticker.isShutdown()) checks = ticker.scheduleWithFixedDelay(() -> {
      long now = System.nanoTime();
      for (Connection o : connections) o.check(now);
    }, 1, 1, TimeUnit.SECONDS);
  }

  public int port() { return server.getLocalPort(); }

  public void stop() {
    synchronized (this) { ticker.shutdownNow(); }
    try { if (server != null) server.close(); } catch (IOException ignored) { }
    for (Connection c : connections) c.close();
  }

  private void accept() {
    while (!server.isClosed()) {
      try {
        Socket socket = server.accept();
        Connection c = new Connection(this, socket);
        long same = connections.stream().filter(o -> o.address.equals(c.address)).count();
        if (connections.size() >= MAX_CONNECTIONS || same >= MAX_PER_ADDRESS) {
          log("too many connections, refused " + c.address);
          socket.close();
          continue;
        }
        opened(c);
        c.start();
      } catch (IOException e) {
        if (server.isClosed()) return;
        log("accept failed: " + e);
        // Out of file descriptors, most likely. Don't spin.
        try { Thread.sleep(500); } catch (InterruptedException i) { return; }
      }
    }
  }

  // Called by connections, on their own threads.

  SSLContext tls() { return tls; }

  byte[] introduction() { return introduction.get(); }

  void log(String message) { log.accept(message); }

  synchronized void closed(Connection c) {
    connections.remove(c);
    if (!connections.isEmpty() || checks == null) return;
    checks.cancel(false);
    checks = null;
  }

  /** Reads one message and carries it out on the main executor. Waits for that, so a sender can't flood it. */
  void received(Connection c, long number, ByteBuffer body) {
    Runnable task;
    try {
      task = parse(c, number, body);
    } catch (Refused e) {
      c.error(e.kind, number);
      return;
    } catch (RuntimeException e) {
      // FlatBuffers for Java has no verifier; reading a damaged message runs off the end of the buffer.
      c.error(ErrorKind.MalformedBody, number);
      return;
    }
    FutureTask<Void> f = new FutureTask<>(task, null);
    main.execute(f);
    try {
      f.get();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } catch (ExecutionException e) {
      log("failed on a message from " + c.address + ": " + e.getCause());
      c.error(ErrorKind.Internal, number);
    }
  }

  private Runnable parse(Connection c, long number, ByteBuffer body) throws Refused {
    Packet p = Packet.getRootAsPacket(body);
    switch (p.payloadType()) {
      case Message.SenderIntroduction: {
        DeviceInfo d = as(p, new SenderIntroduction()).deviceInfo();
        if (d == null) throw new Refused(ErrorKind.MalformedBody);
        Sender s = new Sender(c.address, d.displayName(), d.appName());
        return () -> introduced(c, number, s);
      }
      case Message.Load: {
        Media.Playlist list = Media.read(as(p, new Load()));
        return () -> load(c, number, list);
      }
      case Message.StopPlayback:
        return () -> {
          Held h = c.sender == null ? null : held.remove(c.sender);
          if (h != null) approval.withdraw(c.sender);
          else request(c, number, player::stop);
        };
      case Message.ProgressChanged: {
        ProgressChanged m = as(p, new ProgressChanged());
        if (m.position() == null) throw new Refused(ErrorKind.MalformedBody);
        long ms = Media.millis(m.position());
        return () -> request(c, number, () -> player.seek(ms));
      }
      case Message.PlaybackStateChanged:
        return switch (as(p, new PlaybackStateChanged()).state()) {
          case PlaybackState.Playing -> () -> request(c, number, player::resume);
          case PlaybackState.Paused -> () -> request(c, number, player::pause);
          default -> throw new Refused(ErrorKind.InvalidState);
        };
      case Message.VolumeChanged: {
        float asked = as(p, new VolumeChanged()).volume(), volume = Media.clamp(asked, 0, 1);
        return () -> request(c, number, () -> {
          player.setVolume(volume);
          if (volume != asked) throw new Refused(ErrorKind.VolumeOutOfRange);
        });
      }
      case Message.SpeedChanged: {
        float asked = as(p, new SpeedChanged()).speed(), speed = Media.clamp(asked, Media.MIN_SPEED, Media.MAX_SPEED);
        return () -> request(c, number, () -> {
          player.setSpeed(speed);
          if (speed != asked) throw new Refused(ErrorKind.RateOutOfRange);
        });
      }
      case Message.ChangeTrack: {
        ChangeTrack m = as(p, new ChangeTrack());
        int type = m.trackType();
        Long id = m.hasId() ? Long.valueOf(m.id()) : null;
        if (type > MediaTrackType.Subtitle) throw new Refused(ErrorKind.MalformedBody);
        return () -> request(c, number, () -> player.selectTrack(type, id));
      }
      case Message.AddSubtitleSource: {
        AddSubtitleSource m = as(p, new AddSubtitleSource());
        String url = Media.checkUrl(m.url()), name = m.name();
        boolean select = m.select();
        return () -> request(c, number, () -> player.addSubtitle(url, name, select, kind -> c.error(kind, number)));
      }
      case Message.QueueInsert: {
        QueueInsert m = as(p, new QueueInsert());
        if (m.item() == null) throw new Refused(ErrorKind.MalformedBody);
        Media item = Media.read(m.item());
        int at = position(m.positionType(), m.position(new QueueIndex()));
        return () -> request(c, number, () -> relay(c, Messages.queueInserted(item, player.queueInsert(item, at))));
      }
      case Message.QueueRemove: {
        QueueRemove m = as(p, new QueueRemove());
        int at = position(m.positionType(), m.position(new QueueIndex()));
        return () -> request(c, number, () -> relay(c, Messages.queueRemoved(player.queueRemove(at))));
      }
      case Message.QueueItemSelected: {
        QueueItemSelected m = as(p, new QueueItemSelected());
        int at = position(m.positionType(), m.position(new QueueIndex()));
        return () -> request(c, number, () -> player.queueSelect(at));
      }
      case Message.SetProgressUpdateInterval: {
        SetProgressUpdateInterval m = as(p, new SetProgressUpdateInterval());
        long ms = Media.millis(m.interval());
        if (ms < 100) throw new Refused(ErrorKind.MalformedBody);
        return () -> c.progressMs = Math.min(60_000, (ms + 50) / 100 * 100);
      }
      case Message.StartMirroringSession, Message.MirroringSessionDescription:
        throw new Refused(ErrorKind.UnsupportedFormat);
      // FCast's own senders offer to serve files over the connection as soon as they connect. That
      // isn't supported, and an error here would look like something went wrong.
      case Message.CompanionHelloRequest, Message.Error:
        return () -> { };
      default:
        throw new Refused(ErrorKind.InvalidPayloadType);
    }
  }

  @SuppressWarnings("unchecked")
  private static <T extends Table> T as(Packet p, T into) throws Refused {
    T t = (T) p.payload(into);
    if (t == null) throw new Refused(ErrorKind.MalformedBody);
    return t;
  }

  private static int position(byte type, Table index) throws Refused {
    return switch (type) {
      case QueuePosition.Front -> Player.FRONT;
      case QueuePosition.Back -> Player.BACK;
      case QueuePosition.Index -> {
        if (index == null) throw new Refused(ErrorKind.MalformedBody);
        yield ((QueueIndex) index).index();
      }
      default -> throw new Refused(ErrorKind.MalformedBody);
    };
  }

  // From here on, everything runs on the main executor.

  private void introduced(Connection c, long number, Sender s) {
    if (c.sender != null) return;
    c.sender = s;
    switch (access.check(s)) {
      case ALLOWED -> welcome(c);
      case BLOCKED -> refuse(c, number);
      case UNKNOWN -> { }
    }
  }

  private void welcome(Connection c) {
    if (c.welcomed || c.isClosed()) return;
    c.welcomed = true;
    for (byte[] m : player.snapshot()) c.send(m);
  }

  private void refuse(Connection c, long number) {
    c.error(ErrorKind.InvalidState, number);
    c.finish();
  }

  private void load(Connection c, long number, Media.Playlist list) {
    if (c.sender != null && !c.welcomed) {
      Held old = held.get(c.sender);
      if (old == null && held.size() >= MAX_ASKING) {
        refuse(c, number);
        return;
      }
      Held h = new Held(c, number);
      h.requests.add(() -> load(c, number, list));
      held.put(c.sender, h);
      if (old == null) approval.ask(c.sender);
      return;
    }
    request(c, number, () -> {
      loadedBy = c;
      loadNumber = number;
      relay(c, Messages.load(list));
      player.load(list);
    });
  }

  /** Carries out a request, or holds it if the sender is still waiting to be allowed. */
  private void request(Connection c, long number, Request r) {
    if (!c.welcomed) {
      Held h = c.sender == null ? null : held.get(c.sender);
      if (h != null && h.from == c && h.requests.size() < MAX_HELD) h.requests.add(() -> run(c, number, r));
      else c.error(ErrorKind.InvalidState, number);
      return;
    }
    run(c, number, r);
  }

  private void run(Connection c, long number, Request r) {
    try {
      r.run();
    } catch (Refused e) {
      c.error(e.kind, number);
    }
  }

  private void relay(Connection from, byte[] message) {
    for (Connection c : connections) if (c.welcomed && c != from) c.send(message);
  }

  /** Passes on what the person at the TV decided about a sender. */
  public void answer(Sender s, Answer answer) {
    Held h = held.remove(s);
    if (answer == Answer.ALLOW) {
      access.allow(s);
      if (h != null) {
        // The sender may have gone by now. It still asked, and someone said yes. This goes before
        // the welcome, so that the first state it hears is not from before its video.
        h.from.welcomed = true;
        for (Runnable r : h.requests) r.run();
        for (byte[] m : player.snapshot()) h.from.send(m);
      }
      for (Connection c : connections) if (s.equals(c.sender)) welcome(c);
      return;
    }
    if (answer == Answer.BLOCK) access.block(s);
    if (h != null) refuse(h.from, h.number);
    if (answer == Answer.BLOCK) drop(s);
  }

  /** Forgets a sender, so it has to ask again. Ends its connections. */
  public void forget(Sender s) {
    access.forget(s);
    drop(s);
  }

  private void drop(Sender s) {
    for (Connection c : connections) if (c.sender != null && access.check(c.sender) != Access.Decision.ALLOWED && c.address.equals(s.address())) c.finish();
  }

  public void broadcast(byte[] message) { relay(null, message); }

  /** Sends progress to each sender as often as it asked for. */
  public void progress(byte[] message, boolean now) {
    long time = System.nanoTime() / 1_000_000;
    for (Connection c : connections) {
      if (!c.welcomed || !now && time - c.lastProgress < c.progressMs - 50) continue;
      c.lastProgress = time;
      c.send(message);
    }
  }

  /** How often {@link #progress} needs calling, in milliseconds. */
  public long progressInterval() {
    return connections.stream().filter(c -> c.welcomed).mapToLong(c -> c.progressMs).min().orElse(1000);
  }

  /** Tells senders that playback failed. */
  public void failed(int kind) {
    for (Connection c : connections) if (c.welcomed) c.error(kind, c == loadedBy ? loadNumber : -1);
  }
}
