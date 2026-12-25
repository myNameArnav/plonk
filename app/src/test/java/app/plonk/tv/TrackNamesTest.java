package app.plonk.tv;

import static org.junit.Assert.*;

import java.util.List;
import org.junit.Test;

public class TrackNamesTest {
  @Test public void joinsWhatThereIs() {
    assertEquals("5.1 · DTS", TrackNames.join("5.1", null, "", "DTS"));
    assertEquals("", TrackNames.join(null, ""));
  }

  @Test public void showsOnlyTitlesThatSaySomething() {
    assertEquals("Commentary with the cast", TrackNames.extra("English", "Commentary with the cast", false));
    assertEquals("Signs & Songs", TrackNames.extra("English", "Signs & Songs", false));
    assertEquals("", TrackNames.extra("English", "SomeGroup - best rips!", false));
    assertEquals("", TrackNames.extra("English", "english", true));
  }

  @Test public void shortensTitles() {
    assertEquals("Signs", TrackNames.extra("English", "English (Signs) [Group]", false));
    assertEquals("Modified", TrackNames.extra("English", "English (Modified) [Group]", true));
    assertEquals("Latin American", TrackNames.extra("Spanish", "Latin American [Group]", false));
    assertEquals("English [Group]", TrackNames.extra("English", "English [Group]", true));
  }

  @Test public void showsAnyTitleWhenNothingElseTellsTracksApart() {
    assertEquals("SomeGroup", TrackNames.extra("English", "SomeGroup", true));
  }

  @Test public void leavesOutFileNames() {
    assertEquals("", TrackNames.label("Some.Film.2020.1080p.BluRay-GROUP"));
    assertEquals("", TrackNames.label(null));
    assertEquals("film.srt", TrackNames.label(" film.srt "));
  }

  @Test public void findsWhatIsBeingSaid() {
    TrackNames.Text signs = new TrackNames.Text("en", true), english = new TrackNames.Text("en-US", false), french = new TrackNames.Text("fr", false), unknown = new TrackNames.Text(null, false);
    assertEquals(1, TrackNames.transcript(List.of(signs, english, french), "en", "fr"));
    assertEquals(2, TrackNames.transcript(List.of(signs, english, french), "ja", "fr"));
    assertEquals(1, TrackNames.transcript(List.of(french, unknown), "en", "en"));
    assertEquals(-1, TrackNames.transcript(List.of(signs, french), "en", "en"));
  }

  @Test public void putsTheOwnLanguageFirst() {
    assertEquals(List.of(1, 3, 0, 2, 4), TrackNames.order(java.util.Arrays.asList("ar", "en", "fr", "en-GB", null), "en"));
    assertEquals(List.of(0, 1), TrackNames.order(List.of("ar", "en"), "de"));
  }

  @Test public void goesBackFurtherAfterALongerBreak() {
    assertEquals(0, Playback.rewind(59_000));
    assertEquals(5000, Playback.rewind(60_000));
    assertEquals(10_000, Playback.rewind(3_600_000));
  }

  @Test public void findsTheUsualSubtitles() {
    TrackNames.Text signs = new TrackNames.Text("en", true), english = new TrackNames.Text("en", false), american = new TrackNames.Text("en-US", false), french = new TrackNames.Text("fr", false), unknown = new TrackNames.Text(null, false);
    assertEquals(2, TrackNames.like(List.of(french, signs, english), english));
    assertEquals(1, TrackNames.like(List.of(french, signs, english), signs));
    assertEquals(1, TrackNames.like(List.of(english, american), american));
    assertEquals(0, TrackNames.like(List.of(english, english), american));
    // A part is better than nothing, but someone who only wants the signs doesn't want it all.
    assertEquals(1, TrackNames.like(List.of(french, signs), english));
    assertEquals(-1, TrackNames.like(List.of(french, english), signs));
    assertEquals(-1, TrackNames.like(List.of(french, unknown), english));
  }

  @Test public void knowsWhatAFileStartsWith() {
    assertEquals(0, TrackNames.own(List.of(false, false)));
    assertEquals(1, TrackNames.own(List.of(false, true, true)));
  }
}
