package app.plonk.tv;

import android.content.Context;
import android.hardware.display.DisplayManager;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.view.Display;
import androidx.annotation.OptIn;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.audio.AudioCapabilities;
import app.plonk.tv.fcast.Messages;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** What this TV can play, in FCast's tokens. Senders use it to decide whether to convert first. */
@OptIn(markerClass = UnstableApi.class)
final class Capabilities {
  private static final String[][] VIDEO = {{"video/avc", "h264"}, {"video/hevc", "h265"}, {"video/x-vnd.on2.vp8", "vp8"},
      {"video/x-vnd.on2.vp9", "vp9"}, {"video/av01", "av1"}};
  private static final String[][] AUDIO = {{"audio/mp4a-latm", "aac"}, {"audio/mpeg", "mp3"}, {"audio/ac3", "ac3"}, {"audio/eac3", "eac3"},
      {"audio/vnd.dts", "dts"}, {"audio/flac", "flac"}, {"audio/opus", "opus"}, {"audio/vorbis", "vorbis"}};

  private Capabilities() {}

  static Messages.Capabilities of(Context c) {
    Set<String> decoders = new HashSet<>();
    for (MediaCodecInfo info : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos())
      if (!info.isEncoder()) for (String type : info.getSupportedTypes()) decoders.add(type.toLowerCase(Locale.ROOT));
    List<String> audio = tokens(AUDIO, decoders);
    audio.add("pcm");
    // Formats the TV has no decoder for but its audio output takes as they are.
    AudioCapabilities output = AudioCapabilities.getCapabilities(c, AudioAttributes.DEFAULT, null);
    if (output.supportsEncoding(C.ENCODING_AC3) && !audio.contains("ac3")) audio.add("ac3");
    if (output.supportsEncoding(C.ENCODING_E_AC3) && !audio.contains("eac3")) audio.add("eac3");
    if (output.supportsEncoding(C.ENCODING_DTS) && !audio.contains("dts")) audio.add("dts");

    Display display = c.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
    List<String> hdr = new ArrayList<>();
    if (display.getHdrCapabilities() != null) for (int type : display.getHdrCapabilities().getSupportedHdrTypes()) {
      if (type == Display.HdrCapabilities.HDR_TYPE_HDR10) hdr.add("hdr10");
      if (type == Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS) hdr.add("hdr10+");
      if (type == Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION) hdr.add("dolby-vision");
    }
    int width = 0, height = 0;
    for (Display.Mode m : display.getSupportedModes()) {
      width = Math.max(width, m.getPhysicalWidth());
      height = Math.max(height, m.getPhysicalHeight());
    }
    return new Messages.Capabilities(List.of("hls", "dash", "mp4", "quicktime", "mkv", "webm", "mpegts", "flv", "ogg", "wav"),
        tokens(VIDEO, decoders), audio, List.of("srt", "vtt", "ssa", "ass", "ttml", "pgs", "dvb", "dvd"), hdr, width, height);
  }

  private static List<String> tokens(String[][] all, Set<String> decoders) {
    List<String> found = new ArrayList<>();
    for (String[] f : all) if (decoders.contains(f[0])) found.add(f[1]);
    return found;
  }
}
