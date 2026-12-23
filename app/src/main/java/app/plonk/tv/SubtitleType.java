package app.plonk.tv;

import android.net.Uri;
import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/** Finds out what kind of subtitles a URL holds. FCast doesn't say, and the player has to know. */
@OptIn(markerClass = UnstableApi.class)
final class SubtitleType {
  private SubtitleType() {}

  /** Reads the start of the file. Gives a MIME type, or null if it can't be read. Answers on another thread. */
  static void find(String url, Map<String, String> headers, Consumer<String> found) {
    new Thread(() -> {
      DataSource source = Playback.http(headers).createDataSource();
      String type = null;
      try {
        source.open(new DataSpec(Uri.parse(url)));
        byte[] start = new byte[1024];
        int n = 0;
        for (int r; n < start.length && (r = source.read(start, n, start.length - n)) != C.RESULT_END_OF_INPUT; ) n += r;
        type = of(start, n);
      } catch (IOException | RuntimeException e) {
        android.util.Log.w(ReceiverService.TAG, "can't read subtitles: " + e);
      } finally {
        try { source.close(); } catch (IOException ignored) { }
      }
      found.accept(type);
    }, "subtitle").start();
  }

  static String of(byte[] start, int length) {
    boolean utf16 = length > 1 && ((start[0] & 0xff) == 0xff && (start[1] & 0xff) == 0xfe || (start[0] & 0xff) == 0xfe && (start[1] & 0xff) == 0xff);
    String s = new String(start, 0, length, utf16 ? StandardCharsets.UTF_16 : StandardCharsets.UTF_8).replace("\ufeff", "").trim().toLowerCase(Locale.ROOT);
    if (s.startsWith("webvtt")) return MimeTypes.TEXT_VTT;
    if (s.startsWith("[script info]") || s.contains("[v4+ styles]")) return MimeTypes.TEXT_SSA;
    if (s.contains("<tt ") || s.contains(":tt ") || s.contains("<tt>")) return MimeTypes.APPLICATION_TTML;
    if (s.contains("-->")) return MimeTypes.APPLICATION_SUBRIP;
    return null;
  }
}
