package app.plonk.tv;

import static org.junit.Assert.*;

import org.junit.Test;

public class EndCreditsTest {
  private static final long CREDITS = 100_000;
  private final EndCredits end = new EndCredits();

  @Test public void noticesWhenTheVideoGetsThere() {
    assertFalse(end.reached(99_900, CREDITS, -1));
    assertTrue(end.reached(100_100, CREDITS, -1));
    // It may have to wait, such as for a menu to close.
    assertTrue(end.reached(105_000, CREDITS, -1));
  }

  @Test public void noticesAfterGoingSomewhereBefore() {
    assertFalse(end.reached(50_000, CREDITS, 50_000));
    assertTrue(end.reached(100_000, CREDITS, 50_000));
  }

  @Test public void leavesWhoeverWentThereAlone() {
    assertFalse(end.reached(10_000, CREDITS, -1));
    assertFalse(end.reached(110_000, CREDITS, 110_000));
    assertFalse(end.reached(120_000, CREDITS, 110_000));
  }

  @Test public void staysForSomeoneWhoGoesBackToThem() {
    end.reached(10_000, CREDITS, -1);
    end.reached(110_000, CREDITS, 110_000);
    assertFalse(end.reached(98_000, CREDITS, 98_000));
    assertFalse(end.reached(100_000, CREDITS, 98_000));
  }

  @Test public void playsCreditsItWasStartedIn() {
    assertFalse(end.reached(110_000, CREDITS, -1));
    assertFalse(end.reached(111_000, CREDITS, -1));
  }

  @Test public void startsOverWithTheNextVideo() {
    end.reached(99_000, CREDITS, -1);
    assertTrue(end.reached(100_000, CREDITS, -1));
    end.reset();
    // The old position, seen once more, must not count for the new video.
    assertFalse(end.reached(100_100, CREDITS, -1));
  }

  @Test public void needsCredits() {
    assertFalse(end.reached(99_000, -1, -1));
    assertFalse(end.reached(200_000, -1, -1));
  }
}
