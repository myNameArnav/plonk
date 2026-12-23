package app.plonk.tv.fcast;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Which senders may control this TV. A sender is allowed by address, name and app together.
 * Blocking covers the whole address, so changing the name doesn't get around it.
 */
public final class Access {
  public enum Decision { ALLOWED, BLOCKED, UNKNOWN }

  private final Set<Sender> allowed = new LinkedHashSet<>();
  private final Set<Sender> blocked = new LinkedHashSet<>();
  private final Consumer<String> save;

  /** @param saved what {@code save} was last given, or null */
  public Access(String saved, Consumer<String> save) {
    this.save = save;
    if (saved == null) return;
    for (String line : saved.split("\n")) {
      String[] f = line.split("\t", -1);
      if (f.length == 4) (f[0].equals("+") ? allowed : blocked).add(new Sender(f[1], f[2], f[3]));
    }
  }

  public Decision check(Sender s) {
    for (Sender b : blocked) if (b.address().equals(s.address())) return Decision.BLOCKED;
    return allowed.contains(s) ? Decision.ALLOWED : Decision.UNKNOWN;
  }

  public void allow(Sender s) {
    allowed.add(s);
    save();
  }

  public void block(Sender s) {
    allowed.removeIf(a -> a.address().equals(s.address()));
    blocked.add(s);
    save();
  }

  public void forget(Sender s) {
    allowed.remove(s);
    blocked.remove(s);
    save();
  }

  public List<Sender> allowed() { return List.copyOf(allowed); }

  public List<Sender> blocked() { return List.copyOf(blocked); }

  private void save() {
    StringBuilder b = new StringBuilder();
    for (Sender s : allowed) line(b, '+', s);
    for (Sender s : blocked) line(b, '-', s);
    save.accept(b.toString());
  }

  private static void line(StringBuilder b, char sign, Sender s) {
    b.append(sign).append('\t').append(s.address()).append('\t').append(s.name()).append('\t').append(s.app()).append('\n');
  }
}
