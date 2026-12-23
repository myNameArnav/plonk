package app.plonk.tv.fcast;

import FCast.V4.*;
import com.google.flatbuffers.FlatBufferBuilder;
import java.util.List;
import java.util.function.ToIntFunction;

/** Builds the bodies of the FCast v4 messages a receiver sends. */
public final class Messages {
  private Messages() {}

  /** A track as senders see it. The type is an FCast.V4.MediaTrackType. */
  public record Track(long id, int type, String language, String title, int width, int height) {}

  /** What this TV can play, in the tokens the FCast schema defines. */
  public record Capabilities(List<String> containers, List<String> video, List<String> audio, List<String> subtitles,
      List<String> hdr, int width, int height) {}

  private static byte[] packet(byte type, ToIntFunction<FlatBufferBuilder> body) {
    FlatBufferBuilder b = new FlatBufferBuilder(256);
    b.finish(Packet.createPacket(b, type, body.applyAsInt(b)));
    return b.sizedByteArray();
  }

  public static byte[] introduction(String name, String app, String version, Capabilities c) {
    return packet(Message.ReceiverIntroduction, b -> {
      int device = DeviceInfo.createDeviceInfo(b, b.createString(name), b.createString(app), b.createString(version));
      int media = MediaCapabilities.createMediaCapabilities(b, strings(b, List.of("http", "https")), strings(b, c.containers),
          strings(b, c.video), strings(b, c.audio), strings(b, c.subtitles), strings(b, c.hdr), strings(b, List.of()), true, false);
      DisplayCapabilities.startDisplayCapabilities(b);
      DisplayCapabilities.addResolution(b, VideoResolution.createVideoResolution(b, c.width, c.height));
      int display = DisplayCapabilities.endDisplayCapabilities(b);
      int audio = AudioCapabilities.createAudioCapabilities(b, 0.01f);
      return ReceiverIntroduction.createReceiverIntroduction(b, device, ReceiverCapabilities.createReceiverCapabilities(b, media, display, audio));
    });
  }

  /** A Load for the other senders. Request headers are left out, since they may hold credentials. */
  public static byte[] load(Media.Playlist p) {
    byte[] all = load(p, true);
    // A queue can outgrow what one packet may hold. Its links and titles matter most.
    return all.length < Connection.MAX_PACKET ? all : load(p, false);
  }

  private static byte[] load(Media.Playlist p, boolean details) {
    return packet(Message.Load, b -> {
      if (!p.queue()) return Load.createLoad(b, MediaSource.Single, item(b, p.items().get(0), details));
      int[] items = new int[p.items().size()];
      for (int i = 0; i < items.length; i++) items[i] = queueItem(b, p.items().get(i), details);
      int vector = Queue.createItemsVector(b, items);
      Queue.startQueue(b);
      Queue.addItems(b, vector);
      Queue.addStartIndex(b, p.start());
      Queue.addAutoplay(b, p.autoplay());
      return Load.createLoad(b, MediaSource.Queue, Queue.endQueue(b));
    });
  }

  private static int queueItem(FlatBufferBuilder b, Media m, boolean details) {
    int item = item(b, m, details);
    QueueItem.startQueueItem(b);
    QueueItem.addMediaItem(b, item);
    if (m.playMs() > 0) QueueItem.addPlaybackDuration(b, Time.createTime(b, m.playMs() * 1000));
    return QueueItem.endQueueItem(b);
  }

  private static int item(FlatBufferBuilder b, Media m, boolean details) {
    int container = b.createString(m.container()), url = b.createString(m.url()), title = string(b, m.title()), thumbnail = string(b, m.thumbnail());
    int metadata = details ? metadata(b, m) : 0;
    int extra = details && !m.extra().isEmpty() ? MediaItem.createExtraMetadataVector(b, m.extra().stream().mapToInt(e -> entry(b, e)).toArray()) : 0;
    MediaItem.startMediaItem(b);
    MediaItem.addContainer(b, container);
    MediaItem.addSourceUrl(b, url);
    if (title != 0) MediaItem.addTitle(b, title);
    if (thumbnail != 0) MediaItem.addThumbnailUrl(b, thumbnail);
    if (m.startMs() > 0) MediaItem.addStartTime(b, Time.createTime(b, m.startMs() * 1000));
    if (m.volume() != null) MediaItem.addVolume(b, m.volume());
    if (m.speed() != null) MediaItem.addSpeed(b, m.speed());
    if (metadata != 0) {
      MediaItem.addMetadataType(b, m.audio() == null ? Metadata.Video : Metadata.Audio);
      MediaItem.addMetadata(b, metadata);
    }
    if (extra != 0) MediaItem.addExtraMetadata(b, extra);
    return MediaItem.endMediaItem(b);
  }

  private static int string(FlatBufferBuilder b, String s) { return s == null ? 0 : b.createString(s); }

  /** Artist, album and chapters, or 0 if there are none. */
  private static int metadata(FlatBufferBuilder b, Media m) {
    if (m.audio() == null && m.chapters().isEmpty()) return 0;
    int[] all = new int[m.chapters().size()];
    for (int i = 0; i < all.length; i++) {
      Media.Chapter c = m.chapters().get(i);
      int title = b.createString(c.title()), skip = string(b, c.skipLabel());
      Chapter.startChapter(b);
      Chapter.addStart(b, Time.createTime(b, c.startMs() * 1000));
      if (c.lengthMs() > 0) Chapter.addLength(b, Time.createTime(b, c.lengthMs() * 1000));
      Chapter.addTitle(b, title);
      if (skip != 0) Chapter.addSkipLabel(b, skip);
      all[i] = Chapter.endChapter(b);
    }
    if (m.audio() == null) return VideoMetadata.createVideoMetadata(b, VideoMetadata.createChaptersVector(b, all));
    int artist = string(b, m.audio().artist()), album = string(b, m.audio().album()), chapters = AudioMetadata.createChaptersVector(b, all);
    AudioMetadata.startAudioMetadata(b);
    if (artist != 0) AudioMetadata.addArtist(b, artist);
    if (album != 0) AudioMetadata.addAlbum(b, album);
    AudioMetadata.addChapters(b, chapters);
    return AudioMetadata.endAudioMetadata(b);
  }

  private static int entry(FlatBufferBuilder b, Media.Entry e) {
    int key = b.createString(e.key()), value = value(b, e.value());
    MetadataKV.startMetadataKV(b);
    MetadataKV.addKey(b, key);
    MetadataKV.addValueType(b, type(e.value()));
    if (value != 0) MetadataKV.addValue(b, value);
    return MetadataKV.endMetadataKV(b);
  }

  private static byte type(Object value) {
    return value instanceof String ? GenericMetaValue.String : value instanceof Double ? GenericMetaValue.Float : value instanceof Long ? GenericMetaValue.Int
        : value instanceof List ? GenericMetaValue.List : value instanceof Media.Entry ? GenericMetaValue.KVPair : GenericMetaValue.NONE;
  }

  private static int value(FlatBufferBuilder b, Object value) {
    if (value instanceof String s) return GenericMetaString.createGenericMetaString(b, b.createString(s));
    if (value instanceof Double d) return GenericMetaFloat.createGenericMetaFloat(b, d);
    if (value instanceof Long l) return GenericMetaInt.createGenericMetaInt(b, l);
    if (value instanceof Media.Entry e) return entry(b, e);
    if (!(value instanceof List<?> list)) return 0;
    int[] all = new int[list.size()];
    for (int i = 0; i < all.length; i++) {
      Object o = list.get(i);
      int v = value(b, o);
      WrappedGenericMetaValue.startWrappedGenericMetaValue(b);
      WrappedGenericMetaValue.addValueType(b, type(o));
      if (v != 0) WrappedGenericMetaValue.addValue(b, v);
      all[i] = WrappedGenericMetaValue.endWrappedGenericMetaValue(b);
    }
    return GenericMetaList.createGenericMetaList(b, GenericMetaList.createValueVector(b, all));
  }

  /** @param durationMs negative when unknown */
  public static byte[] progress(long positionMs, long durationMs) {
    return packet(Message.ProgressChanged, b -> {
      ProgressChanged.startProgressChanged(b);
      ProgressChanged.addPosition(b, Time.createTime(b, Math.max(0, positionMs) * 1000));
      if (durationMs >= 0) ProgressChanged.addDuration(b, Time.createTime(b, durationMs * 1000));
      return ProgressChanged.endProgressChanged(b);
    });
  }

  /** @param state an FCast.V4.PlaybackState */
  public static byte[] state(int state) {
    return packet(Message.PlaybackStateChanged, b -> PlaybackStateChanged.createPlaybackStateChanged(b, state));
  }

  public static byte[] volume(float volume) {
    return packet(Message.VolumeChanged, b -> VolumeChanged.createVolumeChanged(b, volume));
  }

  public static byte[] speed(float speed) {
    return packet(Message.SpeedChanged, b -> SpeedChanged.createSpeedChanged(b, speed));
  }

  public static byte[] tracks(List<Track> tracks) {
    return packet(Message.TracksAvailable, b -> {
      int[] all = new int[tracks.size()];
      for (int i = 0; i < all.length; i++) {
        Track t = tracks.get(i);
        int language = b.createString(t.language), title = t.title == null ? 0 : b.createString(t.title);
        byte metaType;
        int meta;
        if (t.type == MediaTrackType.Video) {
          metaType = MediaTrackMetadata.Video;
          VideoTrackMeta.startVideoTrackMeta(b);
          if (t.width > 0 && t.height > 0) VideoTrackMeta.addResolution(b, VideoResolution.createVideoResolution(b, t.width, t.height));
          meta = VideoTrackMeta.endVideoTrackMeta(b);
        } else if (t.type == MediaTrackType.Audio) {
          metaType = MediaTrackMetadata.Audio;
          AudioTrackMeta.startAudioTrackMeta(b);
          meta = AudioTrackMeta.endAudioTrackMeta(b);
        } else {
          metaType = MediaTrackMetadata.Subtitle;
          SubtitleTrackMeta.startSubtitleTrackMeta(b);
          meta = SubtitleTrackMeta.endSubtitleTrackMeta(b);
        }
        all[i] = MediaTrack.createMediaTrack(b, t.id, language, title, metaType, meta);
      }
      return TracksAvailable.createTracksAvailable(b, TracksAvailable.createTracksVector(b, all));
    });
  }

  /** @param id null when no track of that type is on */
  public static byte[] trackSelected(int type, Long id) {
    return packet(Message.ChangeTrack, b -> {
      ChangeTrack.startChangeTrack(b);
      if (id != null) ChangeTrack.addId(b, id);
      ChangeTrack.addTrackType(b, type);
      return ChangeTrack.endChangeTrack(b);
    });
  }

  public static byte[] queueSelected(int index) {
    return packet(Message.QueueItemSelected, b -> QueueItemSelected.createQueueItemSelected(b, QueuePosition.Index, QueueIndex.createQueueIndex(b, index)));
  }

  public static byte[] queueInserted(Media m, int index) {
    return packet(Message.QueueInsert, b -> {
      int item = queueItem(b, m, true);
      return QueueInsert.createQueueInsert(b, item, QueuePosition.Index, QueueIndex.createQueueIndex(b, index));
    });
  }

  public static byte[] queueRemoved(int index) {
    return packet(Message.QueueRemove, b -> QueueRemove.createQueueRemove(b, QueuePosition.Index, QueueIndex.createQueueIndex(b, index)));
  }

  /** @param packetNumber the sender's packet that caused it, or negative when none did */
  public static byte[] error(int kind, long packetNumber) {
    return packet(Message.Error, b -> {
      FCast.V4.Error.startError(b);
      FCast.V4.Error.addKind(b, kind);
      if (packetNumber >= 0) FCast.V4.Error.addPacketNum(b, packetNumber);
      return FCast.V4.Error.endError(b);
    });
  }

  private static int strings(FlatBufferBuilder b, List<String> values) {
    int[] offsets = new int[values.size()];
    for (int i = 0; i < offsets.length; i++) offsets[i] = b.createString(values.get(i));
    b.startVector(4, offsets.length, 4);
    for (int i = offsets.length - 1; i >= 0; i--) b.addOffset(offsets[i]);
    return b.endVector();
  }
}
