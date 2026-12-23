package app.plonk.tv.fcast;

import static org.junit.Assert.assertNotNull;

import FCast.V4.*;
import com.google.flatbuffers.FlatBufferBuilder;
import com.google.flatbuffers.Table;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.cert.X509Certificate;
import java.util.Base64;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.ToIntFunction;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/** The sender's half of FCast v4, for tests. */
final class TestSender implements AutoCloseable {
  final BlockingQueue<Packet> messages = new LinkedBlockingQueue<>();
  final BlockingQueue<Integer> opcodes = new LinkedBlockingQueue<>();
  volatile boolean ended, answerPings = true;
  String fingerprint, protocol;
  private final Socket raw;
  private final SSLSocket tls;

  /** Connects and moves to TLS, but doesn't introduce itself. */
  TestSender(int port) throws Exception {
    raw = new Socket(InetAddress.getLoopbackAddress(), port);
    raw.getOutputStream().write(Connection.frame(Connection.VERSION, "{\"version\":4}".getBytes()));
    DataInputStream plain = new DataInputStream(raw.getInputStream());
    plain.readFully(new byte[Integer.reverseBytes(plain.readInt())]);
    X509TrustManager any = new X509TrustManager() {
      public void checkClientTrusted(X509Certificate[] c, String a) { }
      public void checkServerTrusted(X509Certificate[] c, String a) { }
      public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
    };
    SSLContext context = SSLContext.getInstance("TLS");
    context.init(null, new TrustManager[] {any}, null);
    tls = (SSLSocket) context.getSocketFactory().createSocket(raw, "localhost", port, true);
    tls.startHandshake();
    protocol = tls.getSession().getProtocol();
    fingerprint = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256")
        .digest(tls.getSession().getPeerCertificates()[0].getPublicKey().getEncoded()));
    Thread t = new Thread(this::read);
    t.setDaemon(true);
    t.start();
  }

  static TestSender introduced(int port, String name) throws Exception {
    TestSender s = new TestSender(port);
    s.introduce(name);
    assertNotNull("introduction", s.next(Message.ReceiverIntroduction));
    return s;
  }

  private void read() {
    try {
      DataInputStream in = new DataInputStream(tls.getInputStream());
      while (true) {
        byte[] p = new byte[Integer.reverseBytes(in.readInt())];
        in.readFully(p);
        opcodes.add((int) p[0]);
        if (p[0] == Connection.PING && answerPings) raw(Connection.frame(Connection.PONG, new byte[0]));
        if (p[0] == Connection.FLATBUF) messages.add(Packet.getRootAsPacket(ByteBuffer.wrap(p, 1, p.length - 1).slice()));
      }
    } catch (IOException e) {
      ended = true;
    }
  }

  void raw(byte[] bytes) throws IOException {
    synchronized (tls) {
      tls.getOutputStream().write(bytes);
    }
  }

  void send(byte[] flatbuf) throws IOException { raw(Connection.frame(Connection.FLATBUF, flatbuf)); }

  void send(byte type, ToIntFunction<FlatBufferBuilder> body) throws IOException {
    FlatBufferBuilder b = new FlatBufferBuilder();
    b.finish(Packet.createPacket(b, type, body.applyAsInt(b)));
    send(b.sizedByteArray());
  }

  void introduce(String name) throws IOException {
    send(Message.SenderIntroduction, b -> SenderIntroduction.createSenderIntroduction(b,
        DeviceInfo.createDeviceInfo(b, b.createString(name), b.createString("Test"), b.createString("1"))));
  }

  void load(String url, String... header) throws IOException {
    send(Message.Load, b -> {
      int[] headers = new int[header.length / 2];
      for (int i = 0; i < headers.length; i++)
        headers[i] = RequestHeader.createRequestHeader(b, b.createString(header[2 * i]), b.createString(header[2 * i + 1]));
      int list = MediaItem.createHeadersVector(b, headers), container = b.createString("video/mp4"), u = b.createString(url);
      MediaItem.startMediaItem(b);
      MediaItem.addContainer(b, container);
      MediaItem.addSourceUrl(b, u);
      MediaItem.addHeaders(b, list);
      MediaItem.addStartTime(b, Time.createTime(b, 90_000_000));
      return Load.createLoad(b, MediaSource.Single, MediaItem.endMediaItem(b));
    });
  }

  /** The next message of this type, dropping others before it. Null if none comes. */
  Packet next(byte type) throws InterruptedException {
    long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    for (Packet p; (p = messages.poll(end - System.nanoTime(), TimeUnit.NANOSECONDS)) != null; ) if (p.payloadType() == type) return p;
    return null;
  }

  FCast.V4.Error nextError() throws InterruptedException {
    Packet p = next(Message.Error);
    assertNotNull("an error", p);
    return as(p, new FCast.V4.Error());
  }

  @SuppressWarnings("unchecked")
  static <T extends Table> T as(Packet p, T into) { return (T) p.payload(into); }

  boolean endsWithin(int seconds) throws InterruptedException {
    for (int i = 0; i < seconds * 50 && !ended; i++) Thread.sleep(20);
    return ended;
  }

  @Override public void close() throws IOException { raw.close(); }
}
