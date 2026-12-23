package app.plonk.tv;

import static org.junit.Assert.*;

import java.nio.charset.StandardCharsets;
import org.junit.Test;

public class SubtitleTypeTest {
  private static String of(String s) { return of(s.getBytes(StandardCharsets.UTF_8)); }
  private static String of(byte[] b) { return SubtitleType.of(b, b.length); }

  @Test public void recognisesSubtitlesByContent() {
    assertEquals("text/vtt", of("\ufeffWEBVTT\n\n00:01.000 --> 00:02.000\nHi"));
    assertEquals("application/x-subrip", of("1\r\n00:00:01,000 --> 00:00:02,000\r\nHi"));
    assertEquals("application/x-subrip", of("\ufeff1\n00:00:01,000 --> 00:00:02,000\nHi".getBytes(StandardCharsets.UTF_16LE)));
    assertEquals("text/x-ssa", of("[Script Info]\nTitle: x"));
    assertEquals("application/ttml+xml", of("<?xml version=\"1.0\"?><tt xmlns=\"http://www.w3.org/ns/ttml\">"));
    assertNull(of("<!doctype html><title>Sign in</title>"));
    assertNull(of(""));
  }
}
