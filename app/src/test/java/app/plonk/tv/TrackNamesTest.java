package app.plonk.tv;

import static org.junit.Assert.*;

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
}
