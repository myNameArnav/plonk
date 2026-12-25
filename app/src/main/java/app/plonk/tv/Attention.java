package app.plonk.tv;

/** Notices when a queue has been playing by itself for so long that maybe nobody is watching. Times are in milliseconds. */
final class Attention {
  static final int ITEMS = 3;
  static final long TIME_MS = 90 * 60_000;
  /** How long an app may take to catch up when the queue moves on. */
  static final long FOLLOW_MS = 15_000;

  private long touchedAt;
  private int items;
  private long followUntil;

  /** Someone did something, on the remote or from an app. */
  void touched(long now) {
    touchedAt = now;
    items = 0;
    followUntil = 0;
  }

  /** The queue moved on by itself. Returns whether to ask. */
  boolean movedOn(long now) {
    followUntil = now + FOLLOW_MS;
    return ++items >= ITEMS && now - touchedAt >= TIME_MS;
  }

  /** Whether what an app asks for now is probably its answer to the queue moving on, and nobody's wish. */
  boolean follows(long now) { return now < followUntil; }

  /** An app asked for something that it also does by itself after the queue moved on. */
  void asked(long now) { if (!follows(now)) touched(now); }

  /** An app sent something to play. When that is how it follows the queue, more may come once it plays. */
  void loaded(long now) {
    asked(now);
    if (follows(now)) followUntil = now + FOLLOW_MS;
  }
}
