package app.plonk.tv.fcast;

import FCast.V4.AudioMetadata;
import FCast.V4.ErrorKind;
import FCast.V4.GenericMetaFloat;
import FCast.V4.GenericMetaInt;
import FCast.V4.GenericMetaList;
import FCast.V4.GenericMetaString;
import FCast.V4.GenericMetaValue;
import FCast.V4.MediaSource;
import FCast.V4.Metadata;
import FCast.V4.MetadataKV;
import FCast.V4.Queue;
import FCast.V4.QueueItem;
import FCast.V4.RequestHeader;
import FCast.V4.Time;
import FCast.V4.VideoMetadata;
import FCast.V4.WrappedGenericMetaValue;
import com.google.flatbuffers.Table;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * One thing to play. Times are in milliseconds. In a queue that plays by itself, the next one follows after
 * {@code playMs}, or at the end if that is 0. Volume, speed and audio are null when not given.
 */
public record Media(String container, String url, String title, String thumbnail, long startMs, long playMs,
    Float volume, Float speed, Map<String, String> headers, Audio audio, List<Chapter> chapters, List<Entry> extra) {

  public static final int MAX_QUEUE = 256;
  private static final int MAX_CHAPTERS = 500, MAX_DEPTH = 32;

  /** The length is 0 when not given, and the skip label is null when the sender doesn't suggest skipping it. */
  public record Chapter(long startMs, long lengthMs, String title, String skipLabel) {}

  /** Given for sound only. Either may be null. */
  public record Audio(String artist, String album) {}

  /** Metadata without a set meaning, kept for other senders. The value is a String, Long, Double, List, Entry or null. */
  public record Entry(String key, Object value) {}

  /**
   * Many parts of a FlatBuffers message can point at the same text, so a small one could unpack to more
   * than the TV's memory holds.
   */
  private static final class Budget {
    private int left = 4 * Connection.MAX_PACKET;

    String text(String s) throws Refused {
      spend(s == null ? 0 : s.length());
      return s;
    }

    void spend(int n) throws Refused {
      if ((left -= n) < 0) throw new Refused(ErrorKind.MalformedBody);
    }
  }

  /** What a Load asks for: one item, or a queue. */
  public record Playlist(List<Media> items, int start, boolean queue, boolean autoplay) {}

  static Playlist read(FCast.V4.Load load) throws Refused {
    Budget budget = new Budget();
    switch (load.sourceType()) {
      case MediaSource.Single:
        return new Playlist(List.of(read((FCast.V4.MediaItem) load.source(new FCast.V4.MediaItem()), 0, budget)), 0, false, true);
      case MediaSource.Queue:
        Queue q = (Queue) load.source(new Queue());
        int n = q.itemsLength();
        if (n < 1) throw new Refused(ErrorKind.MalformedBody);
        if (n > MAX_QUEUE) throw new Refused(ErrorKind.QueueFull);
        List<Media> items = new ArrayList<>();
        for (int i = 0; i < n; i++) items.add(read(q.items(i), budget));
        int start = q.hasStartIndex() ? q.startIndex() : 0;
        if (start >= n) throw new Refused(ErrorKind.QueuePositionOutOfRange);
        return new Playlist(items, start, true, q.autoplay());
      default:
        throw new Refused(ErrorKind.MalformedBody);
    }
  }

  static Media read(QueueItem q) throws Refused { return read(q, new Budget()); }

  private static Media read(QueueItem q, Budget budget) throws Refused { return read(q.mediaItem(), millis(q.playbackDuration()), budget); }

  private static Media read(FCast.V4.MediaItem m, long playMs, Budget budget) throws Refused {
    if (m == null || m.container() == null) throw new Refused(ErrorKind.MalformedBody);
    Map<String, String> headers = new LinkedHashMap<>();
    for (int i = 0; i < m.headersLength(); i++) {
      RequestHeader h = m.headers(i);
      String key = budget.text(h.key()), value = budget.text(h.value());
      // Anything else could smuggle a second header into the request.
      if (key == null || value == null || !key.matches("[A-Za-z0-9!#$%&'*+.^_`|~-]+") || !value.matches("[\\t\\x20-\\x7e]*"))
        throw new Refused(ErrorKind.MalformedBody);
      headers.put(key, value);
    }
    AudioMetadata audio = m.metadataType() == Metadata.Audio ? (AudioMetadata) m.metadata(new AudioMetadata()) : null;
    return new Media(budget.text(m.container()), checkUrl(budget.text(m.sourceUrl())), budget.text(m.title()), budget.text(m.thumbnailUrl()), millis(m.startTime()), playMs,
        m.hasVolume() ? Float.valueOf(clamp(m.volume(), 0, 1)) : null,
        m.hasSpeed() ? Float.valueOf(clamp(m.speed(), MIN_SPEED, MAX_SPEED)) : null, headers,
        audio == null ? null : new Audio(budget.text(audio.artist()), budget.text(audio.album())), chapters(m, audio, budget), extra(m, budget));
  }

  private static List<Chapter> chapters(FCast.V4.MediaItem m, AudioMetadata audio, Budget budget) throws Refused {
    VideoMetadata video = m.metadataType() == Metadata.Video ? (VideoMetadata) m.metadata(new VideoMetadata()) : null;
    int n = video != null ? video.chaptersLength() : audio != null ? audio.chaptersLength() : 0;
    List<Chapter> all = new ArrayList<>();
    for (int i = 0; i < Math.min(n, MAX_CHAPTERS); i++) {
      FCast.V4.Chapter c = video != null ? video.chapters(i) : audio.chapters(i);
      String title = budget.text(c.title()), skip = budget.text(c.skipLabel());
      if (title == null) throw new Refused(ErrorKind.MalformedBody);
      budget.spend(16);
      all.add(new Chapter(millis(c.start()), millis(c.length()), title, skip == null || skip.isBlank() ? null : skip));
    }
    return List.copyOf(all);
  }

  private static List<Entry> extra(FCast.V4.MediaItem m, Budget budget) throws Refused {
    List<Entry> all = new ArrayList<>();
    for (int i = 0; i < m.extraMetadataLength(); i++) all.add(entry(m.extraMetadata(i), budget, 0));
    return Collections.unmodifiableList(all);
  }

  private static Entry entry(MetadataKV e, Budget budget, int depth) throws Refused {
    String key = budget.text(e.key());
    if (key == null) throw new Refused(ErrorKind.MalformedBody);
    return new Entry(key, value(e.valueType(), e::value, budget, depth + 1));
  }

  private static Object value(byte type, UnaryOperator<Table> get, Budget budget, int depth) throws Refused {
    if (depth > MAX_DEPTH) throw new Refused(ErrorKind.MalformedBody);
    budget.spend(16);
    Table into = switch (type) {
      case GenericMetaValue.String -> new GenericMetaString();
      case GenericMetaValue.Float -> new GenericMetaFloat();
      case GenericMetaValue.Int -> new GenericMetaInt();
      case GenericMetaValue.List -> new GenericMetaList();
      case GenericMetaValue.KVPair -> new MetadataKV();
      default -> null;
    };
    Table t = into == null ? null : get.apply(into);
    if (t instanceof GenericMetaString s) return budget.text(s.value());
    if (t instanceof GenericMetaFloat f) return f.value();
    if (t instanceof GenericMetaInt i) return i.value();
    if (t instanceof MetadataKV e) return entry(e, budget, depth);
    if (!(t instanceof GenericMetaList l)) return null;
    List<Object> all = new ArrayList<>();
    for (int i = 0; i < l.valueLength(); i++) {
      WrappedGenericMetaValue v = l.value(i);
      all.add(value(v.valueType(), v::value, budget, depth + 1));
    }
    return Collections.unmodifiableList(all);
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
