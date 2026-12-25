package app.plonk.tv;

import static org.junit.Assert.*;

import androidx.media3.common.C;
import androidx.media3.common.audio.AudioProcessor;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import org.junit.Test;

public class SoundTest {
  private static final int RATE = 48_000;

  private interface Wave { double at(int channel, double seconds); }

  private static double tone(double hz, double db, double t) { return Math.pow(10, db / 20) * Math.sqrt(2) * Math.sin(2 * Math.PI * hz * t); }

  /** Two seconds, in the pieces a decoder would give. */
  private static short[] play(boolean night, boolean voices, int channels, Wave w) throws Exception {
    Sound s = new Sound();
    s.set(night, voices);
    s.configure(new AudioProcessor.AudioFormat(RATE, channels, C.ENCODING_PCM_16BIT));
    s.flush(AudioProcessor.StreamMetadata.DEFAULT);
    short[] all = new short[2 * RATE * channels];
    ShortBuffer to = ShortBuffer.wrap(all);
    for (int from = 0; from < 2 * RATE; from += 1000) {
      ByteBuffer in = ByteBuffer.allocateDirect(2000 * channels).order(ByteOrder.nativeOrder());
      for (int i = from; i < from + 1000; i++) for (int c = 0; c < channels; c++) in.putShort(sample(w.at(c, i / (double) RATE)));
      in.flip();
      s.queueInput(in);
      assertFalse(in.hasRemaining());
      to.put(s.getOutput().asShortBuffer());
    }
    assertFalse(to.hasRemaining());
    return all;
  }

  private static short sample(double v) { return (short) Math.max(-32768, Math.min(32767, Math.round(v * 32768))); }

  /** How loud a channel is in the last half second, in dB. */
  private static double level(short[] all, int channels, int channel) {
    double sum = 0;
    for (int i = RATE * 3 / 2; i < 2 * RATE; i++) sum += Math.pow(all[i * channels + channel] / 32768.0, 2);
    return 10 * Math.log10(sum / (RATE / 2.0));
  }

  @Test public void leavesTheSoundAloneWhenOff() throws Exception {
    Wave w = (c, t) -> tone(300 + 100 * c, -3, t);
    short[] all = play(false, false, 6, w);
    for (int i = 0; i < 2 * RATE; i++) for (int c = 0; c < 6; c++) assertEquals(sample(w.at(c, i / (double) RATE)), all[6 * i + c]);
  }

  @Test public void nightModeBringsLoudAndQuietTogether() throws Exception {
    double quiet = level(play(true, false, 2, (c, t) -> tone(500, -40, t)), 2, 0), loud = level(play(true, false, 2, (c, t) -> tone(500, -8, t)), 2, 0);
    assertTrue("quiet " + quiet, quiet > -37);
    assertTrue("loud " + loud, loud < -14 && loud > -22);
  }

  @Test public void nightModeKeepsTheBalance() throws Exception {
    short[] all = play(true, false, 6, (c, t) -> tone(500, c == 0 ? -10 : -20, t));
    for (int c = 1; c < 6; c++) assertEquals(10, level(all, 6, 0) - level(all, 6, c), 0.2);
  }

  @Test public void nightGainNeverJumps() {
    for (double l = -90; l < 6; l += 0.1) {
      double step = Sound.nightGain(l) - Sound.nightGain(l + 0.1);
      assertTrue(l + " " + step, step >= -1e-9 && step < 0.1);
    }
  }

  @Test public void liftsTheSpeechChannel() throws Exception {
    short[] all = play(false, true, 6, (c, t) -> tone(1000, -25, t));
    double speech = level(all, 6, 2);
    for (int c : new int[] {0, 1, 3, 4, 5}) assertTrue(speech - level(all, 6, c) > 6);
    assertTrue(speech > -25);
  }

  @Test public void liftsWhatBothSidesShareInStereo() throws Exception {
    double shared = level(play(false, true, 2, (c, t) -> tone(1000, -25, t)), 2, 0), apart = level(play(false, true, 2, (c, t) -> tone(1000, -25, t) * (c == 0 ? 1 : -1)), 2, 0);
    assertTrue("shared " + shared, shared > -24);
    assertTrue("apart " + apart, apart < -28);
  }

  @Test public void neverOverloads() throws Exception {
    for (int channels : new int[] {1, 2, 3, 4, 6, 8}) for (short s : play(true, true, channels, (c, t) -> t < 0.5 ? tone(2500, -60, t) : Math.signum(Math.sin(2 * Math.PI * 2500 * t))))
      assertTrue(channels + " " + s, Math.abs(s) <= 0.95 * 32768);
  }

  @Test public void fadesInWithoutAClick() throws Exception {
    short[] all = play(true, true, 1, (c, t) -> tone(100, -30, t));
    for (int i = 1; i < all.length; i++) assertTrue(i + "", Math.abs(all[i] - all[i - 1]) < 80);
  }
}
