package app.plonk.tv.fcast;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;

/**
 * One sender's socket. It exchanges versions in the clear, moves the same socket to TLS 1.3, then
 * passes packets to the {@link Receiver}. One thread reads and one writes, so a sender that stops
 * reading holds up nobody else.
 */
final class Connection {
  static final int PLAYBACK_ERROR = 9, VERSION = 11, PING = 12, PONG = 13, FLATBUF = 20;
  static final int MAX_PACKET = 512 * 1024;
  private static final int MAX_VERSION_PACKET = 1024, MAX_WAITING = 256;
  private static final int HANDSHAKE_MS = 10_000;
  private static final long PING_NS = 3_000_000_000L, DEAD_NS = 10_000_000_000L, INTRODUCE_NS = 15_000_000_000L, FINISH_NS = 2_000_000_000L;
  private static final Pattern VERSION_BODY = Pattern.compile("\"version\"\\s*:\\s*(\\d{1,9})\\b");
  private static final byte[] END = new byte[0];

  private final Receiver receiver;
  private final Socket raw;
  private final BlockingQueue<byte[]> out = new LinkedBlockingQueue<>(MAX_WAITING);
  private final long opened = System.nanoTime();
  private volatile long lastRead = opened, lastPing = opened;
  private volatile long finishing;
  private volatile boolean secure, closed;

  final String address;
  // Used on the main executor only, except that the ticker reads whether sender is set.
  volatile Sender sender;
  boolean welcomed;
  long progressMs = 500, lastProgress;

  Connection(Receiver receiver, Socket raw) {
    this.receiver = receiver;
    this.raw = raw;
    String a = raw.getInetAddress().getHostAddress();
    int scope = a.indexOf('%');
    address = scope < 0 ? a : a.substring(0, scope);
  }

  void start() {
    new Thread(this::read, "fcast-read").start();
  }

  private void read() {
    try {
      raw.setTcpNoDelay(true);
      raw.setSoTimeout(HANDSHAKE_MS);
      SSLSocket tls = handshake();
      if (tls == null) return;
      raw.setSoTimeout(0);
      secure = true;
      lastRead = System.nanoTime();
      OutputStream to = tls.getOutputStream();
      new Thread(() -> write(to), "fcast-write").start();
      send(receiver.introduction());

      InputStream from = tls.getInputStream();
      // The Version packet was number 0.
      for (long number = 1; ; number++) {
        byte[] packet = readPacket(from, MAX_PACKET);
        switch (packet[0]) {
          case PING -> enqueue(frame(PONG, END));
          case PONG, VERSION -> { }
          case FLATBUF -> receiver.received(this, number, ByteBuffer.wrap(packet, 1, packet.length - 1).slice());
          default -> error(FCast.V4.ErrorKind.InvalidOpcode, number);
        }
      }
    } catch (IOException | RuntimeException e) {
      receiver.log(address + " disconnected: " + e);
    } finally {
      close();
    }
  }

  /** Returns null if the sender doesn't speak version 4. */
  private SSLSocket handshake() throws IOException {
    OutputStream plain = raw.getOutputStream();
    plain.write(frame(VERSION, "{\"version\":4}".getBytes(StandardCharsets.US_ASCII)));
    // Unbuffered: the bytes after this packet belong to TLS.
    byte[] first = readPacket(raw.getInputStream(), MAX_VERSION_PACKET);
    Matcher m = VERSION_BODY.matcher(new String(first, 1, first.length - 1, StandardCharsets.UTF_8));
    if (first[0] != VERSION || !m.find() || Integer.parseInt(m.group(1)) < 4) {
      plain.write(frame(PLAYBACK_ERROR, "{\"message\":\"This receiver needs a sender that supports FCast version 4\"}".getBytes(StandardCharsets.US_ASCII)));
      raw.shutdownOutput();
      // Closing with unread input would reset the connection and lose the message.
      byte[] rest = new byte[4096];
      for (int i = 0; i < 16 && raw.getInputStream().read(rest) >= 0; i++) { }
      return null;
    }
    SSLContext context = receiver.tls();
    SSLSocket tls = (SSLSocket) context.getSocketFactory().createSocket(raw, address, raw.getPort(), true);
    tls.setUseClientMode(false);
    tls.setEnabledProtocols(new String[] {"TLSv1.3"});
    tls.startHandshake();
    return tls;
  }

  private byte[] readPacket(InputStream in, int max) throws IOException {
    byte[] size = new byte[4];
    readFully(in, size);
    int n = ByteBuffer.wrap(size).order(ByteOrder.LITTLE_ENDIAN).getInt();
    if (n < 1 || n > max) throw new IOException("bad packet size " + Integer.toUnsignedString(n));
    byte[] packet = new byte[n];
    readFully(in, packet);
    return packet;
  }

  private void readFully(InputStream in, byte[] b) throws IOException {
    for (int at = 0; at < b.length; ) {
      int n = in.read(b, at, b.length - at);
      if (n < 0) throw new EOFException();
      at += n;
      lastRead = System.nanoTime();
    }
  }

  static byte[] frame(int opcode, byte[] body) {
    return ByteBuffer.allocate(5 + body.length).order(ByteOrder.LITTLE_ENDIAN).putInt(body.length + 1).put((byte) opcode).put(body).array();
  }

  private void write(OutputStream to) {
    try {
      for (byte[] packet; (packet = out.take()) != END; ) to.write(packet);
      // Closing outright could reset the connection before the sender has read the last message.
      if (!closed) raw.shutdownOutput();
    } catch (IOException | InterruptedException e) {
      receiver.log(address + " write failed: " + e);
      close();
    }
  }

  void send(byte[] flatbuf) {
    // The other side has to hang up on anything larger.
    if (flatbuf.length < MAX_PACKET) enqueue(frame(FLATBUF, flatbuf));
    else receiver.log("left out a message of " + flatbuf.length + " bytes");
  }

  void error(int kind, long number) { send(Messages.error(kind, number)); }

  private void enqueue(byte[] packet) {
    if (!closed && !out.offer(packet)) {
      receiver.log(address + " isn't reading");
      close();
    }
  }

  /** Called every second. Notices senders that vanished, which TCP alone may take many minutes to do. */
  void check(long now) {
    if (sender == null && now - opened > INTRODUCE_NS) close();
    if (finishing != 0 && now - finishing > FINISH_NS) close();
    if (!secure) return;
    if (now - lastRead > DEAD_NS) {
      receiver.log(address + " stopped answering");
      close();
    } else if (now - lastRead > PING_NS && now - lastPing > PING_NS) {
      lastPing = now;
      enqueue(frame(PING, END));
    }
  }

  /** Closes once everything queued has been written. */
  void finish() {
    welcomed = false;
    if (finishing == 0) finishing = System.nanoTime();
    if (!out.offer(END)) close();
  }

  void close() {
    if (closed) return;
    closed = true;
    out.clear();
    out.offer(END);
    // Not the SSLSocket: closing that can wait for a write that is stuck.
    try { raw.close(); } catch (IOException ignored) { }
    receiver.closed(this);
  }

  boolean isClosed() { return closed; }
}
