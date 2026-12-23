package app.plonk.tv.fcast;

/**
 * Who is on the other end of a connection, as far as FCast can tell. The names are whatever the
 * sender claims; only the address is observed.
 */
public record Sender(String address, String name, String app) {
  private static final int MAX_NAME = 40;

  public Sender {
    name = clean(name);
    app = clean(app);
  }

  /** What the TV shows: the device's name, else the app's, else the address. */
  public String label() {
    return !name.isEmpty() ? name : !app.isEmpty() ? app : address;
  }

  /** Drops control and text-direction characters, so a name can't disguise itself on screen. */
  private static String clean(String s) {
    if (s == null) return "";
    StringBuilder out = new StringBuilder();
    s.codePoints().filter(c -> {
      int type = Character.getType(c);
      return type != Character.CONTROL && type != Character.FORMAT && type != Character.SURROGATE
          && type != Character.LINE_SEPARATOR && type != Character.PARAGRAPH_SEPARATOR;
    }).limit(MAX_NAME).forEach(out::appendCodePoint);
    return out.toString().trim();
  }
}
