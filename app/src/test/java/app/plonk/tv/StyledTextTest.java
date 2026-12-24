package app.plonk.tv;

import static org.junit.Assert.*;

import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.Test;

public class StyledTextTest {
  private static final String HEAD = "[Script Info]\r\nPlayResY: 1080\r\n[V4+ Styles]\r\nFormat: Name, Fontname\r\nStyle: Default,Arial\r\n";
  private static final String EVENTS = "[Events]\r\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\r\n";

  @Test public void readsTimes() {
    assertEquals(3_723_450, StyledText.time("1:02:03.45"));
    assertEquals(5_000, StyledText.time(" 0:00:05:00"));
    assertEquals(-1, StyledText.time("5"));
    assertEquals(-1, StyledText.time("a:b:c.d"));
  }

  @Test public void splitsAFileIntoLines() {
    List<StyledText.Line> l = StyledText.file(HEAD + EVENTS
        + "Comment: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,note\r\n"
        + "Dialogue: 2,0:00:01.00,0:00:03.50,Default,,0,0,0,,{\\pos(1,2)}One, two\r\n"
        + "Dialogue: 0,0:00:09.00,0:00:08.00,Default,,0,0,0,,backwards\r\n"
        + "Dialogue: 0,0:00:04.00,0:00:05.00,Default,,0,0,0,,Three\r\n[Fonts]\r\nfontname: a.ttf\r\n");
    assertEquals(2, l.size());
    assertEquals(1000, l.get(0).start());
    assertEquals(2500, l.get(0).duration());
    assertEquals("0,2,Default,,0,0,0,,{\\pos(1,2)}One, two", l.get(0).text());
    assertEquals("1,0,Default,,0,0,0,,Three", l.get(1).text());
    String header = new String(l.get(0).script().header(), StandardCharsets.UTF_8);
    assertTrue(header.contains("Style: Default,Arial") && header.contains("fontname: a.ttf"));
    assertFalse(header.contains("Dialogue:"));
  }

  @Test public void leavesUnusualLayoutsToThePlayer() {
    assertNull(StyledText.file(HEAD + "[Events]\nFormat: Start, End, Text\nDialogue: 0:00:01.00,0:00:02.00,Hi"));
  }

  @Test public void completesHeadersWithoutEvents() {
    String h = new String(StyledText.header((HEAD + "\0").getBytes(StandardCharsets.UTF_8)), StandardCharsets.UTF_8);
    assertTrue(h.contains("[Events]\nFormat: Layer, Start, End"));
    assertFalse(h.contains("\0"));
    byte[] whole = (HEAD + EVENTS).getBytes(StandardCharsets.UTF_8);
    assertArrayEquals(whole, StyledText.header(whole));
  }

  private static StyledText.Line line(String text) { return new StyledText.Line(null, 0, 1000, "0,0,Default,,0,0,0,," + text); }

  @Test public void leavesOutStyles() {
    StyledText.Words w = StyledText.words(List.of(line("{\\i1}One,{\\i0} two\\Nthree"), line("{\\an8\\fs40}Shop"), line("{\\pos(10,20)}Open"),
        line("{\\blur3}Four"), line("{\\bord2}Four"), line("{\\p1}m 0 0 l 10 10{\\p0}"), line("{\\fad(100,0)}")));
    assertEquals("One, two\nthree\nFour", w.spoken());
    assertEquals("Shop\nOpen", w.written());
  }

  @Test public void picksOutFonts() {
    assertTrue(StyledText.isFont("A.TTF", "application/octet-stream"));
    assertTrue(StyledText.isFont("a", "application/x-truetype-font"));
    assertTrue(StyledText.isFont("a", "application/vnd.ms-opentype"));
    assertFalse(StyledText.isFont("cover.jpg", "image/jpeg"));
  }
}
