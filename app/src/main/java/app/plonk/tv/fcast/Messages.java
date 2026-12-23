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
    return packet(Message.Load, b -> {
      if (!p.queue()) return Load.createLoad(b, MediaSource.Single, item(b, p.items().get(0)));
      int[] items = new int[p.items().size()];
      for (int i = 0; i < items.length; i++) items[i] = queueItem(b, p.items().get(i));
      int vector = Queue.createItemsVector(b, items);
      Queue.startQueue(b);
      Queue.addItems(b, vector);
      Queue.addStartIndex(b, p.start());
      Queue.addAutoplay(b, p.autoplay());
      return Load.createLoad(b, MediaSource.Queue, Queue.endQueue(b));
    });
  }

  private static int queueItem(FlatBufferBuilder b, Media m) {
    int item = item(b, m);
    QueueItem.startQueueItem(b);
    QueueItem.addMediaItem(b, item);
    return QueueItem.endQueueItem(b);
  }

  private static int item(FlatBufferBuilder b, Media m) {
    int container = b.createString(m.container()), url = b.createString(m.url());
    int title = m.title() == null ? 0 : b.createString(m.title());
    int thumbnail = m.thumbnail() == null ? 0 : b.createString(m.thumbnail());
    MediaItem.startMediaItem(b);
    MediaItem.addContainer(b, container);
    MediaItem.addSourceUrl(b, url);
    if (title != 0) MediaItem.addTitle(b, title);
    if (thumbnail != 0) MediaItem.addThumbnailUrl(b, thumbnail);
    if (m.startMs() > 0) MediaItem.addStartTime(b, Time.createTime(b, m.startMs() * 1000));
    if (m.volume() != null) MediaItem.addVolume(b, m.volume());
    if (m.speed() != null) MediaItem.addSpeed(b, m.speed());
    return MediaItem.endMediaItem(b);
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
      int item = queueItem(b, m);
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
