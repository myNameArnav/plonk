package app.plonk.tv;

import static org.junit.Assert.*;

import org.junit.Test;

public class AttentionTest {
  private static final long HOUR = 3_600_000;

  @Test public void asksAfterSeveralLongEpisodes() {
    Attention a = new Attention();
    a.touched(HOUR);
    assertFalse(a.movedOn(2 * HOUR));
    assertFalse(a.movedOn(3 * HOUR));
    assertTrue(a.movedOn(4 * HOUR));
  }

  @Test public void leavesShortOnesAlone() {
    Attention a = new Attention();
    a.touched(0);
    for (int i = 1; i < 18; i++) assertFalse(a.movedOn(i * 5 * 60_000));
    assertTrue(a.movedOn(18 * 5 * 60_000));
  }

  @Test public void startsOverWhenSomeoneIsThere() {
    Attention a = new Attention();
    a.touched(0);
    a.movedOn(HOUR);
    a.movedOn(2 * HOUR);
    a.touched(2 * HOUR);
    assertFalse(a.movedOn(4 * HOUR));
  }
}
