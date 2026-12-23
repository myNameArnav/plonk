package app.plonk.tv.fcast;

import static org.junit.Assert.*;

import FCast.V4.*;
import java.io.DataInputStream;
import java.io.File;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** Runs a real receiver on a local port, over real sockets and TLS. */
public class ReceiverTest {
  private static final String URL = "http://example.com/a.mp4";
  @Rule public TemporaryFolder dir = new TemporaryFolder();

  private final BlockingQueue<String> calls = new LinkedBlockingQueue<>();
  private final BlockingQueue<Sender> asked = new LinkedBlockingQueue<>(), withdrawn = new LinkedBlockingQueue<>();
  private final List<Media.Playlist> loads = new ArrayList<>();
  private final ExecutorService main = Executors.newSingleThreadExecutor();
  private Identity identity;
  private Access access;
  private Receiver receiver;

  private final Player player = new Player() {
    public void load(Media.Playlist p) { loads.add(p); calls.add("load"); }
    public void resume() { calls.add("resume"); }
    public void pause() { calls.add("pause"); }
    public void stop() { calls.add("stop"); }
    public void seek(long ms) { calls.add("seek " + ms); }
    public void setSpeed(float s) { calls.add("speed " + s); }
    public void setVolume(float v) { calls.add("volume " + v); }
    public void selectTrack(int type, Long id) { calls.add("track " + type + " " + id); }
    public void addSubtitle(String url, String name, boolean select, java.util.function.IntConsumer failed) { calls.add("subtitle " + url + " " + name + " " + select); }
    public int queueInsert(Media m, int at) { calls.add("insert " + at); return 3; }
    public int queueRemove(int at) throws Refused { throw new Refused(ErrorKind.QueueRemovePlayingItem); }
    public void queueSelect(int at) { calls.add("select " + at); }
    public List<byte[]> snapshot() { return List.of(Messages.volume(0.5f)); }
  };

  @Before public void start() throws Exception {
    identity = Identity.in(dir.getRoot());
    access = new Access(null, s -> { });
    Receiver.Approval approval = new Receiver.Approval() {
      public void ask(Sender s) { asked.add(s); }
      public void withdraw(Sender s) { withdrawn.add(s); }
    };
    Messages.Capabilities c = new Messages.Capabilities(List.of("mp4"), List.of("h264"), List.of("aac"), List.of("srt"), List.of(), 1920, 1080);
    receiver = new Receiver(identity.context(null), main, access, player, approval, () -> Messages.introduction("TV", "Plonk", "1", c), s -> { });
    receiver.start(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
  }

  @After public void stop() {
    receiver.stop();
    main.shutdownNow();
  }

  private TestSender connect(String name) throws Exception { return TestSender.introduced(receiver.port(), name); }

  private TestSender allowed(String name) throws Exception {
    access.allow(new Sender("127.0.0.1", name, "Test"));
    TestSender s = connect(name);
    assertNotNull(s.next(Message.VolumeChanged));
    return s;
  }

  private void onMain(Runnable r) throws Exception { main.submit(r).get(5, TimeUnit.SECONDS); }

  private String call() throws InterruptedException { return calls.poll(5, TimeUnit.SECONDS); }

  @Test public void usesTls13WithThePinnedKey() throws Exception {
    try (TestSender s = new TestSender(receiver.port())) {
      assertEquals("TLSv1.3", s.protocol);
      assertEquals(identity.fingerprint(), s.fingerprint);
      assertEquals(44, s.fingerprint.length());
      ReceiverIntroduction i = TestSender.as(s.next(Message.ReceiverIntroduction), new ReceiverIntroduction());
      assertEquals("TV", i.deviceInfo().displayName());
      assertEquals("h264", i.capabilities().media().videoFormats(0));
      assertTrue(i.capabilities().media().externalSubtitles());
      assertEquals(1920, i.capabilities().display().resolution().width());
    }
    assertEquals("the key is kept", identity.fingerprint(), Identity.in(dir.getRoot()).fingerprint());
  }

  @Test public void replacesADamagedKey() throws Exception {
    java.nio.file.Files.write(new File(dir.getRoot(), "tls.key").toPath(), new byte[] {1, 2, 3});
    assertNotEquals(identity.fingerprint(), Identity.in(dir.getRoot()).fingerprint());
  }

  @Test public void tellsOldSendersTheyAreTooOld() throws Exception {
    for (String version : new String[] {"{\"version\":3}", "{}", "nonsense"}) {
      try (Socket s = new Socket(InetAddress.getLoopbackAddress(), receiver.port())) {
        s.getOutputStream().write(Connection.frame(Connection.VERSION, version.getBytes()));
        // A v3 sender carries on without waiting, and must still get to read the answer.
        s.getOutputStream().write(Connection.frame(1, "{\"container\":\"video/mp4\"}".getBytes()));
        DataInputStream in = new DataInputStream(s.getInputStream());
        in.readFully(new byte[Integer.reverseBytes(in.readInt())]);
        byte[] error = new byte[Integer.reverseBytes(in.readInt())];
        in.readFully(error);
        assertEquals(Connection.PLAYBACK_ERROR, error[0]);
        assertTrue(new String(error).contains("version 4"));
      }
    }
    assertTrue(calls.isEmpty() && asked.isEmpty());
  }

  @Test public void holdsANewSenderUntilItIsAllowed() throws Exception {
    try (TestSender s = connect("Phone")) {
      s.load(URL, "Authorization", "Bearer x");
      s.send(Message.AddSubtitleSource, b -> AddSubtitleSource.createAddSubtitleSource(b, b.createString("http://example.com/a.srt"), true, b.createString("English"), 0));
      Sender who = asked.poll(5, TimeUnit.SECONDS);
      assertEquals("Phone", who.label());
      Thread.sleep(200);
      assertTrue("nothing plays yet", calls.isEmpty());
      assertTrue("and nothing is given away", s.messages.isEmpty());

      onMain(() -> receiver.answer(who, Receiver.Answer.ALLOW));
      assertNotNull(s.next(Message.VolumeChanged));
      assertEquals("load", call());
      assertEquals("subtitle http://example.com/a.srt English true", call());
      Media m = loads.get(0).items().get(0);
      assertEquals(90_000, m.startMs());
      assertEquals("Bearer x", m.headers().get("Authorization"));
    }
    try (TestSender again = connect("Phone")) {
      again.load(URL);
      assertEquals("remembered", "load", call());
    }
    try (TestSender other = connect("Someone else")) {
      other.load(URL);
      assertNotNull("another name on the same address has to ask", asked.poll(5, TimeUnit.SECONDS));
    }
  }

  @Test public void readsChapters() throws Exception {
    try (TestSender s = allowed("Phone")) {
      s.send(Message.Load, b -> {
        int container = b.createString("video/mp4"), url = b.createString(URL), title = b.createString("Opening"), skip = b.createString("Skip song");
        Chapter.startChapter(b);
        Chapter.addTitle(b, title);
        Chapter.addSkipLabel(b, skip);
        Chapter.addStart(b, Time.createTime(b, 5_000_000));
        Chapter.addLength(b, Time.createTime(b, 90_000_000));
        int video = VideoMetadata.createVideoMetadata(b, VideoMetadata.createChaptersVector(b, new int[] {Chapter.endChapter(b)}));
        MediaItem.startMediaItem(b);
        MediaItem.addContainer(b, container);
        MediaItem.addSourceUrl(b, url);
        MediaItem.addMetadataType(b, Metadata.Video);
        MediaItem.addMetadata(b, video);
        return Load.createLoad(b, MediaSource.Single, MediaItem.endMediaItem(b));
      });
      assertEquals("load", call());
      assertEquals(List.of(new Media.Chapter(5000, 90_000, "Opening", "Skip song")), loads.get(0).items().get(0).chapters());
    }
  }

  @Test public void playsWhenTheSenderLeftBeforeItWasAllowed() throws Exception {
    try (TestSender s = connect("One-shot")) { s.load(URL); assertNotNull(asked.poll(5, TimeUnit.SECONDS)); }
    onMain(() -> receiver.answer(new Sender("127.0.0.1", "One-shot", "Test"), Receiver.Answer.ALLOW));
    assertEquals("load", call());
  }

  @Test public void refusesASenderThatIsTurnedDown() throws Exception {
    try (TestSender s = connect("Phone")) {
      s.load(URL);
      Sender who = asked.poll(5, TimeUnit.SECONDS);
      onMain(() -> receiver.answer(who, Receiver.Answer.NOT_NOW));
      FCast.V4.Error e = s.nextError();
      assertEquals(ErrorKind.InvalidState, e.kind());
      assertEquals("names the Load: Version, SenderIntroduction, Load", 2, e.packetNum());
      assertTrue(s.endsWithin(5));
    }
    try (TestSender s = connect("Phone")) {
      s.load(URL);
      Sender who = asked.poll(5, TimeUnit.SECONDS);
      assertNotNull("may ask again", who);
      onMain(() -> receiver.answer(who, Receiver.Answer.BLOCK));
      assertTrue(s.endsWithin(5));
    }
    try (TestSender s = connect("New name")) {
      assertEquals("blocked by address", ErrorKind.InvalidState, s.nextError().kind());
      assertTrue(s.endsWithin(5));
    }
    assertTrue(calls.isEmpty());
  }

  @Test public void stoppingWithdrawsTheQuestion() throws Exception {
    try (TestSender s = connect("Phone")) {
      s.load(URL);
      assertNotNull(asked.poll(5, TimeUnit.SECONDS));
      s.send(Message.StopPlayback, b -> { StopPlayback.startStopPlayback(b); return StopPlayback.endStopPlayback(b); });
      assertNotNull(withdrawn.poll(5, TimeUnit.SECONDS));
    }
  }

  @Test public void ignoresControlsFromAnUnknownSender() throws Exception {
    try (TestSender owner = allowed("Owner"); TestSender s = connect("Phone")) {
      s.send(Messages.state(PlaybackState.Paused));
      assertEquals(ErrorKind.InvalidState, s.nextError().kind());
      owner.load(URL);
      assertEquals("load", call());
      Thread.sleep(200);
      assertTrue("doesn't see what others play", s.messages.isEmpty());
      assertTrue(asked.isEmpty());
    }
  }

  @Test public void carriesOutRequests() throws Exception {
    try (TestSender s = allowed("Phone")) {
      s.send(Messages.state(PlaybackState.Paused));
      s.send(Messages.state(PlaybackState.Playing));
      s.send(Messages.progress(61_500, -1));
      s.send(Messages.volume(0.25f));
      s.send(Messages.speed(1.5f));
      s.send(Messages.trackSelected(MediaTrackType.Subtitle, null));
      s.send(Messages.trackSelected(MediaTrackType.Audio, 4L));
      s.send(Messages.queueSelected(2));
      for (String expected : new String[] {"pause", "resume", "seek 61500", "volume 0.25", "speed 1.5", "track 2 null", "track 1 4", "select 2"})
        assertEquals(expected, call());

      s.send(Messages.volume(7));
      assertEquals("clamped", "volume 1.0", call());
      assertEquals(ErrorKind.VolumeOutOfRange, s.nextError().kind());
      s.send(Messages.speed(Float.NaN));
      assertEquals("speed 1.0", call());
      assertEquals(ErrorKind.RateOutOfRange, s.nextError().kind());
      s.send(Messages.queueRemoved(0));
      assertEquals(ErrorKind.QueueRemovePlayingItem, s.nextError().kind());
      s.send(Message.StopPlayback, b -> { StopPlayback.startStopPlayback(b); return StopPlayback.endStopPlayback(b); });
      assertEquals("stop", call());
    }
  }

  @Test public void keepsSendersInStepWithoutSharingHeaders() throws Exception {
    try (TestSender a = allowed("A"); TestSender b = allowed("B")) {
      a.load(URL, "Cookie", "secret");
      Load seen = TestSender.as(b.next(Message.Load), new Load());
      MediaItem m = (MediaItem) seen.source(new MediaItem());
      assertEquals(URL, m.sourceUrl());
      assertEquals(0, m.headersLength());

      onMain(() -> receiver.broadcast(Messages.state(PlaybackState.Playing)));
      assertNotNull(a.next(Message.PlaybackStateChanged));
      assertNotNull(b.next(Message.PlaybackStateChanged));

      onMain(() -> receiver.failed(ErrorKind.UnsupportedFormat));
      assertEquals("the one that loaded it learns which message failed", 2, a.nextError().packetNum());
      assertFalse(b.nextError().hasPacketNum());
    }
  }

  @Test public void passesOnEverythingButTheHeaders() throws Exception {
    Media.Entry inner = new Media.Entry("season", 2L);
    Media film = new Media("video/mp4", URL, "One", "http://example.com/1.jpg", 4000, 60_000, 0.5f, 1.25f, Map.of("Cookie", "secret"), null,
        List.of(new Media.Chapter(5000, 90_000, "Opening", "Skip song"), new Media.Chapter(95_000, 0, "Rest", null)),
        List.of(new Media.Entry("year", 1999L), new Media.Entry("score", 7.5), new Media.Entry("tags", Arrays.asList("a", inner, null, List.of())), new Media.Entry("in", inner)));
    Media song = new Media("audio/flac", URL, null, null, 0, 0, null, null, Map.of(), new Media.Audio("Someone", null), List.of(), List.of());
    Media.Playlist sent = new Media.Playlist(List.of(film, song), 1, true, true);
    Media bare = new Media(film.container(), film.url(), film.title(), film.thumbnail(), film.startMs(), film.playMs(), film.volume(), film.speed(), Map.of(), null, film.chapters(), film.extra());
    try (TestSender a = allowed("A"); TestSender b = allowed("B")) {
      a.send(Messages.load(sent));
      assertEquals("load", call());
      assertEquals(new Media.Playlist(List.of(bare, song), 1, true, true), loads.get(0));
      assertEquals(loads.get(0), Media.read(TestSender.as(b.next(Message.Load), new Load())));
    }
  }

  @Test public void keepsALongQueueWithinOnePacket() throws Exception {
    List<Media.Chapter> chapters = Collections.nCopies(100, new Media.Chapter(0, 0, "A chapter with quite a long name", null));
    Media m = new Media("video/mp4", URL, "Title", null, 0, 0, null, null, Map.of(), null, chapters, List.of());
    byte[] all = Messages.load(new Media.Playlist(Collections.nCopies(256, m), 0, true, true));
    assertTrue(all.length < Connection.MAX_PACKET);
    Media.Playlist read = Media.read(TestSender.as(Packet.getRootAsPacket(ByteBuffer.wrap(all)), new Load()));
    assertEquals(256, read.items().size());
    assertEquals("Title", read.items().get(255).title());
  }

  @Test public void refusesASmallMessageThatUnpacksToAHugeOne() throws Exception {
    try (TestSender s = allowed("Phone")) {
      s.send(Message.Load, b -> {
        int container = b.createString("video/mp4"), url = b.createString(URL), title = b.createString("x".repeat(100_000));
        MediaItem.startMediaItem(b);
        MediaItem.addContainer(b, container);
        MediaItem.addSourceUrl(b, url);
        MediaItem.addTitle(b, title);
        int item = MediaItem.endMediaItem(b);
        QueueItem.startQueueItem(b);
        QueueItem.addMediaItem(b, item);
        int one = QueueItem.endQueueItem(b);
        int[] items = new int[256];
        Arrays.fill(items, one);
        int vector = Queue.createItemsVector(b, items);
        Queue.startQueue(b);
        Queue.addItems(b, vector);
        return Load.createLoad(b, MediaSource.Queue, Queue.endQueue(b));
      });
      assertEquals(ErrorKind.MalformedBody, s.nextError().kind());
      assertTrue(calls.isEmpty());
    }
  }

  @Test public void sendsProgressAsOftenAsAsked() throws Exception {
    try (TestSender s = allowed("Phone")) {
      assertEquals(500, receiver.progressInterval());
      s.send(Message.SetProgressUpdateInterval, b -> {
        SetProgressUpdateInterval.startSetProgressUpdateInterval(b);
        SetProgressUpdateInterval.addInterval(b, Time.createTime(b, 2_040_000));
        return SetProgressUpdateInterval.endSetProgressUpdateInterval(b);
      });
      s.send(Messages.state(PlaybackState.Paused));
      call();
      assertEquals(2000, receiver.progressInterval());
      onMain(() -> {
        receiver.progress(Messages.progress(1000, 9000), false);
        receiver.progress(Messages.progress(1500, 9000), false);
        receiver.progress(Messages.progress(2000, 9000), true);
      });
      assertEquals(1_000_000, TestSender.as(s.next(Message.ProgressChanged), new ProgressChanged()).position().micros());
      assertEquals(2_000_000, TestSender.as(s.next(Message.ProgressChanged), new ProgressChanged()).position().micros());
    }
  }

  @Test public void survivesBadInput() throws Exception {
    try (TestSender s = allowed("Phone")) {
      byte[] good = Messages.volume(0.5f);
      java.util.Random random = new java.util.Random(1);
      for (int i = 0; i < 300; i++) {
        byte[] bad = i < 20 ? new byte[i] : good.clone();
        if (i >= 20) for (int j = 0; j < 3; j++) bad[random.nextInt(bad.length)] = (byte) random.nextInt();
        s.send(bad);
      }
      for (String url : new String[] {"file:///sdcard/a.mp4", "content://media/1", "javascript:1", "nothing", "http:///a"}) {
        s.messages.clear();
        s.load(url);
      }
      s.load(URL, "X", "a\r\nHost: evil");
      s.raw(Connection.frame(77, new byte[] {1}));
      while (s.nextError().kind() != ErrorKind.InvalidOpcode) { }
      calls.clear();
      s.send(Messages.volume(0.75f));
      assertEquals("still listening", "volume 0.75", call());
      assertTrue("none of it was played", loads.isEmpty());

      s.raw(new byte[] {-1, -1, -1, 127, 20});
      assertTrue("hangs up on an impossible size", s.endsWithin(5));
    }
    try (TestSender s = allowed("Phone")) { s.load(URL); assertEquals("load", call()); }
  }

  @Test public void pingsQuietSendersAndDropsDeadOnes() throws Exception {
    try (TestSender alive = allowed("Alive"); TestSender dead = allowed("Dead")) {
      dead.answerPings = false;
      alive.raw(Connection.frame(Connection.PING, new byte[0]));
      Thread.sleep(300);
      assertTrue(alive.opcodes.contains(Connection.PONG));
      assertTrue(dead.endsWithin(14));
      assertTrue(dead.opcodes.contains(Connection.PING));
      assertFalse(alive.ended);
    }
  }

  @Test public void checksAgainAfterEveryoneLeft() throws Exception {
    try (TestSender first = allowed("Phone")) { first.load(URL); }
    Thread.sleep(500);
    try (TestSender later = connect("Phone")) {
      for (Integer op; (op = later.opcodes.poll(8, TimeUnit.SECONDS)) != null; ) if (op == Connection.PING) return;
      fail("no ping");
    }
  }

  @Test public void limitsConnections() throws Exception {
    List<Socket> open = new ArrayList<>();
    try {
      for (int i = 0; i < 6; i++) open.add(new Socket(InetAddress.getLoopbackAddress(), receiver.port()));
      Thread.sleep(200);
      Socket more = new Socket(InetAddress.getLoopbackAddress(), receiver.port());
      open.add(more);
      more.setSoTimeout(3000);
      int first;
      try { first = more.getInputStream().read(); } catch (java.net.SocketException reset) { first = -1; }
      assertEquals(-1, first);
    } finally {
      for (Socket s : open) s.close();
    }
  }
}
