package app.plonk.tv.fcast;

import FCast.V4.AudioMetadata;
import FCast.V4.ErrorKind;
import FCast.V4.MediaSource;
import FCast.V4.Metadata;
import FCast.V4.Queue;
import FCast.V4.RequestHeader;
import FCast.V4.Time;
import FCast.V4.VideoMetadata;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** One thing to play. The start time is in milliseconds; volume and speed are null when not given. */
public record Media(String container, String url, String title, String thumbnail, long startMs,
    Float volume, Float speed, Map<String, String> headers, List<Chapter> chapters) {

  public static final int MAX_QUEUE = 256;
  private static final int MAX_CHAPTERS = 500;

  /** The length is 0 when not given, and the skip label is null when the sender doesn't suggest skipping it. */
  public record Chapter(long startMs, long lengthMs, String title, String skipLabel) {}

  /** What a Load asks for: one item, or a queue. */
  public record Playlist(List<Media> items, int start, boolean queue, boolean autoplay) {}

  static Playlist read(FCast.V4.Load load) throws Refused {
    switch (load.sourceType()) {
      case MediaSource.Single:
        return new Playlist(List.of(read((FCast.V4.MediaItem) load.source(new FCast.V4.MediaItem()))), 0, false, true);
      case MediaSource.Queue:
        Queue q = (Queue) load.source(new Queue());
        int n = q.itemsLength();
        if (n < 1) throw new Refused(ErrorKind.MalformedBody);
        if (n > MAX_QUEUE) throw new Refused(ErrorKind.QueueFull);
        List<Media> items = new ArrayList<>();
        for (int i = 0; i < n; i++) items.add(read(q.items(i).mediaItem()));
        int start = q.hasStartIndex() ? q.startIndex() : 0;
        if (start >= n) throw new Refused(ErrorKind.QueuePositionOutOfRange);
        return new Playlist(items, start, true, q.autoplay());
      default:
        throw new Refused(ErrorKind.MalformedBody);
    }
  }

  static Media read(FCast.V4.MediaItem m) throws Refused {
    if (m == null || m.container() == null) throw new Refused(ErrorKind.MalformedBody);
    Map<String, String> headers = new LinkedHashMap<>();
    for (int i = 0; i < m.headersLength(); i++) {
      RequestHeader h = m.headers(i);
      String key = h.key(), value = h.value();
      // Anything else could smuggle a second header into the request.
      if (key == null || value == null || !key.matches("[A-Za-z0-9!#$%&'*+.^_`|~-]+") || !value.matches("[\\t\\x20-\\x7e]*"))
        throw new Refused(ErrorKind.MalformedBody);
      headers.put(key, value);
    }
    return new Media(m.container(), checkUrl(m.sourceUrl()), m.title(), m.thumbnailUrl(), millis(m.startTime()),
        m.hasVolume() ? Float.valueOf(clamp(m.volume(), 0, 1)) : null,
        m.hasSpeed() ? Float.valueOf(clamp(m.speed(), MIN_SPEED, MAX_SPEED)) : null, headers, chapters(m));
  }

  private static List<Chapter> chapters(FCast.V4.MediaItem m) throws Refused {
    VideoMetadata video = m.metadataType() == Metadata.Video ? (VideoMetadata) m.metadata(new VideoMetadata()) : null;
    AudioMetadata audio = m.metadataType() == Metadata.Audio ? (AudioMetadata) m.metadata(new AudioMetadata()) : null;
    int n = video != null ? video.chaptersLength() : audio != null ? audio.chaptersLength() : 0;
    List<Chapter> all = new ArrayList<>();
    for (int i = 0; i < Math.min(n, MAX_CHAPTERS); i++) {
      FCast.V4.Chapter c = video != null ? video.chapters(i) : audio.chapters(i);
      if (c.title() == null) throw new Refused(ErrorKind.MalformedBody);
      String skip = c.skipLabel();
      all.add(new Chapter(millis(c.start()), millis(c.length()), c.title(), skip == null || skip.isBlank() ? null : skip));
    }
    return List.copyOf(all);
  }

  public static final float MIN_SPEED = 0.25f, MAX_SPEED = 4;

  static float clamp(float v, float min, float max) {
    return Float.isNaN(v) ? (min > 0 ? 1 : 0) : Math.max(min, Math.min(max, v));
  }

  static long millis(Time t) throws Refused {
    if (t == null) return 0;
    if (t.micros() < 0) throw new Refused(ErrorKind.MalformedBody);
    return t.micros() / 1000;
  }

  /** Only the web: a sender mustn't be able to open files or content on the TV itself. */
  static String checkUrl(String url) throws Refused {
    if (url == null) throw new Refused(ErrorKind.MalformedBody);
    String scheme = url.contains(":") ? url.substring(0, url.indexOf(':')).toLowerCase(Locale.ROOT) : "";
    if (!scheme.equals("http") && !scheme.equals("https")) throw new Refused(ErrorKind.UnsupportedFormat);
    try {
      if (new URI(url.replaceAll("[ |\\[\\]{}\"<>^`\\\\]", "_")).getRawAuthority() == null) throw new Refused(ErrorKind.MalformedBody);
    } catch (URISyntaxException e) {
      throw new Refused(ErrorKind.MalformedBody);
    }
    return url;
  }
}
