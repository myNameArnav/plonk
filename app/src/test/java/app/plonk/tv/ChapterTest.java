package app.plonk.tv;

import static org.junit.Assert.*;

import app.plonk.tv.Chapter.Kind;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public class ChapterTest {
  private static final int MINUTE = 60_000;

  /** Chapters of a minute each. */
  private static List<Chapter> film(String... titles) {
    List<Chapter> all = new ArrayList<>();
    for (String t : titles) all.add(new Chapter(all.size() * MINUTE, -1, t, Chapter.kind(t), null));
    return Chapter.tidy(all, titles.length * MINUTE);
  }

  @Test public void knowsWhatPeopleSkip() {
    for (String t : new String[] {"Intro", "Opening", "OP", "op1", "Opening Credits", "Main Title"}) assertEquals(t, Kind.INTRO, Chapter.kind(t));
    for (String t : new String[] {"Credits", "End Credits", "Ending", "ED 2", "Outro", "Closing Credits", "End Titles"}) assertEquals(t, Kind.CREDITS, Chapter.kind(t));
    for (String t : new String[] {"Recap", "Previously on this show"}) assertEquals(t, Kind.RECAP, Chapter.kind(t));
    for (String t : new String[] {"Preview", "Next Episode Preview"}) assertEquals(t, Kind.PREVIEW, Chapter.kind(t));
    for (String t : new String[] {"", "Chapter 1", "Opening Night", "The End", "Edward", "Introduction", "Operation", "Prologue"}) assertEquals(t, Kind.PLAIN, Chapter.kind(t));
  }

  @Test public void tellsNamesFromNumbers() {
    for (String t : new String[] {"", "Chapter 01", "Scene 4", "00:05:10.200", "12"}) assertFalse(t, new Chapter(0, 1, t, Kind.PLAIN, null).named());
    assertTrue(new Chapter(0, 1, "The heist", Kind.PLAIN, null).named());
  }

  @Test public void sortsAndFillsGaps() {
    List<Chapter> all = Chapter.tidy(List.of(new Chapter(5000, -1, "b", Kind.PLAIN, null), new Chapter(0, 2000, "a", Kind.PLAIN, null),
        new Chapter(5000, 6000, "same start", Kind.PLAIN, null), new Chapter(99_000, -1, "past the end", Kind.PLAIN, null)), 10_000);
    assertEquals(2, all.size());
    assertEquals(2000, all.get(0).end());
    assertEquals("same start", all.get(1).title());
    assertNull(Chapter.at(all, 3000));
    assertEquals("a", Chapter.at(all, 1999).title());
  }

  @Test public void leavesOutOneChapterOverEverything() {
    assertTrue(film("Chapter 1").isEmpty());
  }

  @Test public void doesNotTakeALongFirstSceneForAnIntro() {
    List<Chapter> all = Chapter.tidy(List.of(new Chapter(0, -1, "Opening", Kind.INTRO, null), new Chapter(9 * MINUTE, -1, "Next", Kind.PLAIN, null)), 20 * MINUTE);
    assertEquals(Kind.PLAIN, all.get(0).kind());
  }

  @Test public void takesTheSendersWord() {
    List<Chapter> all = Chapter.tidy(List.of(new Chapter(0, -1, "Sponsor", Kind.PLAIN, "Skip sponsor"), new Chapter(MINUTE, -1, "Talk", Kind.PLAIN, null)), 2 * MINUTE);
    assertTrue(all.get(0).skippable(all));
    assertFalse(all.get(1).skippable(all));
  }

  @Test public void findsClosingCredits() {
    assertEquals(3 * MINUTE, Chapter.closing(film("Prologue", "Opening", "Episode", "Ending", "Preview")));
    assertEquals(-1, Chapter.closing(film("Scene 1", "Intro", "Credits", "Scene 2")));
    assertEquals(-1, Chapter.closing(film("Episode", "Preview")));
  }

  @Test public void skipsOnlyWhereSomethingFollows() {
    List<Chapter> all = film("Scene 1", "Intro", "Scene 2", "Credits", "Scene 3");
    assertTrue(all.get(1).skippable(all));
    assertTrue(all.get(3).skippable(all));
    all = film("Intro", "Scene 1", "End Credits");
    assertFalse(all.get(2).skippable(all));
  }

  @Test public void movesBetweenChapters() {
    List<Chapter> all = film("a", "b", "c");
    assertEquals(MINUTE, Chapter.beside(all, 10_000, 1));
    assertEquals(-1, Chapter.beside(all, 2 * MINUTE + 1, 1));
    assertEquals(MINUTE, Chapter.beside(all, MINUTE + 10_000, -1));
    assertEquals(0, Chapter.beside(all, MINUTE + 1000, -1));
    assertEquals(0, Chapter.beside(all, 500, -1));
    assertEquals(-1, Chapter.beside(List.of(), 500, -1));
  }

  @Test public void readsTheSendersLabel() {
    List<Chapter> all = Chapter.tidy(List.of(new Chapter(0, -1, "", Kind.PLAIN, "Skip Intro"), new Chapter(MINUTE, -1, "", Kind.PLAIN, "Skip the recap"),
        new Chapter(2 * MINUTE, -1, "", Kind.PLAIN, "Skip sponsor"), new Chapter(3 * MINUTE, -1, "Talk", Kind.PLAIN, null)), 4 * MINUTE);
    assertEquals(Kind.INTRO, all.get(0).kind());
    assertEquals(Kind.RECAP, all.get(1).kind());
    assertTrue(all.get(0).routine());
    assertFalse(all.get(2).routine());
  }
}
