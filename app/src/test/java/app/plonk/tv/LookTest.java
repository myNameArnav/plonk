package app.plonk.tv;

import static org.junit.Assert.assertEquals;

import app.plonk.tv.Look.Box;
import app.plonk.tv.Look.Part;
import org.junit.Test;

public class LookTest {
  private static void same(Box a, Box b) {
    assertEquals(a.x(), b.x(), 0.001f);
    assertEquals(a.y(), b.y(), 0.001f);
    assertEquals(a.width(), b.width(), 0.001f);
    assertEquals(a.height(), b.height(), 0.001f);
  }

  @Test public void imagesGrowAwayFromTheNearestEdge() {
    same(new Box(0.3f, 0.8f, 0.4f, 0.1f), Look.resize(new Box(0.4f, 0.85f, 0.2f, 0.05f), 2, 0));
    same(new Box(0.3f, 0.05f, 0.4f, 0.1f), Look.resize(new Box(0.4f, 0.05f, 0.2f, 0.05f), 2, 0));
  }

  @Test public void imagesStayOnTheScreen() {
    same(new Box(0, 0.6f, 1, 0.25f), Look.resize(new Box(0.1f, 0.65f, 0.8f, 0.2f), 2, 0));
    same(new Box(0.4f, 0.95f, 0.2f, 0.05f), Look.resize(new Box(0.4f, 0.93f, 0.2f, 0.05f), 1, -0.08f));
  }

  @Test public void onlyImagesAtTheBottomAreRaised() {
    same(new Box(0.4f, 0.65f, 0.2f, 0.05f), Look.resize(new Box(0.4f, 0.85f, 0.2f, 0.05f), 1, 0.2f));
    same(new Box(0.4f, 0.05f, 0.2f, 0.05f), Look.resize(new Box(0.4f, 0.05f, 0.2f, 0.05f), 1, 0.2f));
  }

  @Test public void amountsStopAndChoicesGoRound() {
    assertEquals(Part.SIZE.choices - 1, Part.SIZE.after(Part.SIZE.choices - 1, 1));
    assertEquals(0, Part.HEIGHT.after(0, -1));
    assertEquals(0, Part.COLOUR.after(Part.COLOUR.choices - 1, 1));
    assertEquals(Part.EDGE.choices - 1, Part.EDGE.after(0, -1));
  }
}
