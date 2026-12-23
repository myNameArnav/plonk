package app.plonk.tv.fcast;

import static app.plonk.tv.fcast.Access.Decision.*;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class AccessTest {
  private String saved;

  @Test public void remembersDecisions() {
    Sender phone = new Sender("10.0.0.2", "Phone\tone\n", "App"), laptop = new Sender("10.0.0.3", "Laptop", null);
    Access a = new Access(null, s -> saved = s);
    a.allow(phone);
    a.block(laptop);
    Access b = new Access(saved, s -> saved = s);
    assertEquals(ALLOWED, b.check(phone));
    assertEquals(UNKNOWN, b.check(new Sender("10.0.0.9", phone.name(), phone.app())));
    assertEquals(BLOCKED, b.check(new Sender("10.0.0.3", "Renamed", "Other")));
    b.block(phone);
    assertEquals(BLOCKED, b.check(phone));
    b.forget(phone);
    assertEquals(UNKNOWN, b.check(phone));
  }

  @Test public void cleansNames() {
    assertEquals("abc", new Sender("a", "a\u202eb\u0000c\n", null).label());
    assertEquals(40, new Sender("a", "x".repeat(500), null).name().length());
    assertEquals("10.0.0.2", new Sender("10.0.0.2", " ", null).label());
  }
}
