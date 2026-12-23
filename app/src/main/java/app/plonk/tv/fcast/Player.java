package app.plonk.tv.fcast;

import java.util.List;
import java.util.function.IntConsumer;

/** What senders can ask of the player. All calls come on the receiver's main executor. */
public interface Player {
  int FRONT = -1, BACK = -2;

  void load(Media.Playlist playlist) throws Refused;
  void resume() throws Refused;
  void pause() throws Refused;
  void stop();
  void seek(long ms) throws Refused;
  void setSpeed(float speed);
  void setVolume(float volume);

  /** @param type an FCast.V4.MediaTrackType; @param id null turns that kind of track off */
  void selectTrack(int type, Long id) throws Refused;

  /** @param failed called with an FCast.V4.ErrorKind if the subtitle turns out not to work */
  void addSubtitle(String url, String name, boolean select, IntConsumer failed) throws Refused;

  /** Positions are an index, {@link #FRONT} or {@link #BACK}. Insert and remove return the index they came to. */
  int queueInsert(Media item, int position) throws Refused;
  int queueRemove(int position) throws Refused;
  void queueSelect(int position) throws Refused;

  /** The messages that bring a newly connected sender up to date. */
  List<byte[]> snapshot();
}
