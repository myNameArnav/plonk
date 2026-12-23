package app.plonk.tv;

import FCast.V4.MediaTrackType;
import FCast.V4.PlaybackState;
import android.app.Activity;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.format.DateFormat;
import android.view.KeyEvent;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.CaptioningManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.common.text.Cue;
import androidx.media3.common.text.CueGroup;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.CaptionStyleCompat;
import androidx.media3.ui.SubtitleView;
import app.plonk.tv.fcast.Media;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/** The video, and the controls for the TV's remote. */
@OptIn(markerClass = UnstableApi.class)
public class PlayerActivity extends Activity implements Playback.Screen, Player.Listener {
  private static final long HIDE_MS = 4000, SEEK_MS = 400, OFFER_MS = 10_000;

  private final Handler main = new Handler(Looper.getMainLooper());
  private final Runnable wait = () -> this.buffering.setVisibility(View.VISIBLE), hide = this::hidePanel, seek = this::commitSeek, clock = this::clock;
  private Playback playback;
  private Player shown;
  private SurfaceView surface;
  private SubtitleView subtitles;
  private StyledView styled;
  private Timeline timeline;
  private View panel, header, menu, error, cover, buffering;
  private ImageView flash;
  private TextView audio, subtitle, skip, offer;
  private View menuFrom;
  /** Where the arrow keys have got to, or -1. */
  private long target = -1;
  private int lastState = -1;
  /** The part that can be skipped now, and since when. */
  private Chapter skippable;
  private long skippableAt;
  private Media artFor;
  private boolean artIsCover;

  @Override protected void onCreate(Bundle state) {
    super.onCreate(state);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED);
    setContentView(R.layout.player);
    surface = findViewById(R.id.surface);
    subtitles = findViewById(R.id.subtitles);
    styled = findViewById(R.id.styled);
    timeline = findViewById(R.id.timeline);
    panel = findViewById(R.id.panel);
    menu = findViewById(R.id.menu);
    error = findViewById(R.id.error);
    header = findViewById(R.id.header);
    cover = findViewById(R.id.cover);
    buffering = findViewById(R.id.buffering);
    flash = findViewById(R.id.flash);
    findViewById(R.id.art).setClipToOutline(true);
    audio = findViewById(R.id.audio);
    subtitle = findViewById(R.id.subtitle);
    CaptioningManager captions = getSystemService(CaptioningManager.class);
    float size = captions.isEnabled() ? captions.getFontScale() : 1;
    styled.setUp(() -> shown == null ? 0 : shown.getCurrentPosition(), size);
    // Measured against the whole screen, or the text would shrink whenever the panel pushes it up.
    subtitles.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * size, true);
    if (captions.isEnabled()) {
      subtitles.setUserDefaultStyle();
    } else {
      subtitles.setStyle(new CaptionStyleCompat(Color.WHITE, Color.TRANSPARENT, Color.TRANSPARENT, CaptionStyleCompat.EDGE_TYPE_OUTLINE, Color.BLACK, null));
    }
    skip = findViewById(R.id.skip);
    offer = findViewById(R.id.offer);
    skip.setOnClickListener(v -> skipChapter());
    audio.setOnClickListener(v -> openMenu(MediaTrackType.Audio, v));
    subtitle.setOnClickListener(v -> openMenu(MediaTrackType.Subtitle, v));
    findViewById(R.id.retry).setOnClickListener(v -> playback.retry());
    findViewById(R.id.close).setOnClickListener(v -> playback.stop());
  }

  @Override protected void onNewIntent(Intent i) {
    super.onNewIntent(i);
    if (shown != null) attach();
  }

  @Override protected void onStart() {
    super.onStart();
    ReceiverService service = ReceiverService.running;
    playback = service == null ? null : service.playback;
    if (playback == null || playback.exo == null) {
      finish();
      return;
    }
    attach();
  }

  /** The player is a new one after each stop, and this screen may outlive it for a moment. */
  private void attach() {
    if (shown != null) shown.removeListener(this);
    shown = playback.exo;
    shown.addListener(this);
    playback.show(this, surface);
    artwork();
    onVideoSizeChanged(shown.getVideoSize());
    onCues(shown.getCurrentCues());
    refresh();
    showPanel();
    clock();
  }

  @Override protected void onStop() {
    super.onStop();
    main.removeCallbacksAndMessages(null);
    if (shown != null) shown.removeListener(this);
    shown = null;
    if (playback != null) playback.hide(this, surface);
  }

  @Override public void close() {
    shown = null;
    main.removeCallbacksAndMessages(null);
    finish();
  }

  // Playback

  @Override public void onVideoSizeChanged(VideoSize s) {
    styled.setVideoSize(s.width, s.height);
    if (s.height > 0) this.<AspectRatioFrameLayout>findViewById(R.id.frame).setAspectRatio(s.width * s.pixelWidthHeightRatio / s.height);
  }

  @Override public void onRenderedFirstFrame() {
    if (cover.getVisibility() == View.VISIBLE) cover.animate().alpha(0).setDuration(200).withEndAction(() -> cover.setVisibility(View.GONE));
  }

  @Override public void onMediaMetadataChanged(MediaMetadata m) {
    artwork();
    song();
  }

  @Override public void onCues(CueGroup g) {
    List<Cue> plain = new ArrayList<>();
    List<StyledText.Line> lines = new ArrayList<>();
    for (Cue c : g.cues) {
      StyledText.Line line = StyledText.line(c);
      if (line == null) plain.add(c);
      else lines.add(line);
    }
    subtitles.setCues(plain);
    styled.show(lines);
  }

  @Override public void onMediaItemTransition(androidx.media3.common.MediaItem item, int reason) {
    cover.animate().cancel();
    cover.setAlpha(1);
    cover.setVisibility(View.VISIBLE);
    target = -1;
    artwork();
    showPanel();
  }

  @Override public void refresh() {
    if (shown == null || playback.exo != shown) return;
    Media m = playback.current();
    int state = playback.state();
    boolean moving = state == PlaybackState.Playing || state == PlaybackState.Buffering;
    surface.setKeepScreenOn(moving);
    // Short waits, such as after a seek, need no announcement.
    if (state != PlaybackState.Buffering) {
      main.removeCallbacks(wait);
      buffering.setVisibility(View.GONE);
    } else if (state != lastState) {
      main.postDelayed(wait, 400);
    }
    song();
    text(R.id.title, m.title() == null ? "" : m.title());
    findViewById(R.id.title).setVisibility(m.title() == null || m.title().isEmpty() || music() ? View.GONE : View.VISIBLE);
    findViewById(R.id.paused).setVisibility(moving ? View.GONE : View.VISIBLE);
    trackButton(audio, R.string.audio, MediaTrackType.Audio, 2);
    trackButton(subtitle, R.string.subtitles, MediaTrackType.Subtitle, 1);
    focusOrder();
    notice();
    showError(playback.failure);
    if (state != lastState) {
      if (!moving && playback.failure == null) showPanel();
      else if (panelShown()) hideSoon();
      lastState = state;
    }
    times();
  }

  /** Up and down go from the timeline to the first button there is. */
  private void focusOrder() {
    int next = R.id.timeline;
    for (View v : new View[] {subtitle, audio, skip}) if (v.getVisibility() == View.VISIBLE) next = v.getId();
    timeline.setNextFocusDownId(next);
    timeline.setNextFocusUpId(next);
  }

  private boolean music() { return playback.choices(MediaTrackType.Video).isEmpty() && !playback.choices(MediaTrackType.Audio).isEmpty(); }

  /** Music gets its cover, title and artist in place of a picture. */
  private void song() {
    if (shown == null) return;
    boolean music = music();
    findViewById(R.id.song).setVisibility(music ? View.VISIBLE : View.GONE);
    // Nothing to darken, and the shade would fall on the cover.
    if (music != (panel.getBackground() == null)) panel.setBackgroundResource(music ? 0 : R.drawable.scrim);
    if (!music) return;
    MediaMetadata d = shown.getMediaMetadata();
    Media m = playback.current();
    CharSequence title = m.title() != null && !m.title().isEmpty() ? m.title() : d.title;
    text(R.id.song_title, title == null ? "" : title.toString());
    text(R.id.song_artist, TrackNames.join(d.artist == null ? null : d.artist.toString(), d.albumTitle == null ? null : d.albumTitle.toString()));
  }

  private void artwork() {
    Media m = playback.current();
    if (shown == null || m == null) return;
    byte[] inside = shown.getMediaMetadata().artworkData;
    if (m == artFor && (artIsCover || inside == null)) return;
    ImageView art = findViewById(R.id.art), backdrop = findViewById(R.id.backdrop);
    if (m != artFor) {
      int space = getResources().getDimensionPixelSize(R.dimen.art_space);
      art.setImageResource(R.drawable.music);
      art.setImageTintList(ColorStateList.valueOf(getColor(R.color.ground)));
      art.setScaleType(ImageView.ScaleType.FIT_CENTER);
      art.setPadding(space, space, space, space);
      backdrop.setImageDrawable(null);
    }
    artFor = m;
    artIsCover = inside != null;
    Artwork.find(m, inside, (sharp, soft) -> {
      if (m != artFor) return;
      art.setImageTintList(null);
      art.setScaleType(ImageView.ScaleType.CENTER_CROP);
      art.setPadding(0, 0, 0, 0);
      art.setImageBitmap(sharp);
      backdrop.setImageBitmap(soft);
    });
  }

  private void notice() {
    String s = null;
    List<Playback.Choice> tracks = playback.choices(MediaTrackType.Audio);
    if (!tracks.isEmpty() && tracks.stream().noneMatch(Playback.Choice::supported))
      s = getString(R.string.audio_unsupported, TrackNames.codec(tracks.get(0).format()));
    else if (playback.subtitleFailed) s = getString(R.string.subtitle_failed);
    TextView notice = findViewById(R.id.notice);
    notice.setText(s);
    notice.setVisibility(s == null ? View.GONE : View.VISIBLE);
  }

  private void showError(Playback.Failure f) {
    boolean was = error.getVisibility() == View.VISIBLE;
    error.setVisibility(f == null ? View.GONE : View.VISIBLE);
    if (f == null) return;
    hidePanel();
    String format = f.format() == null ? "" : TrackNames.codec(f.format());
    // Trying again can't help when the TV has no decoder for it.
    boolean hopeless = f.kind() == FCast.V4.ErrorKind.UnsupportedFormat;
    findViewById(R.id.retry).setVisibility(hopeless ? View.GONE : View.VISIBLE);
    text(R.id.error_help, f.http() == 404 || f.http() == 410 ? getString(R.string.error_gone) : f.http() > 0 ? getString(R.string.error_http, f.http()) : !format.isEmpty() ? getString(R.string.error_format_named, format) : getString(switch (f.kind()) {
      case FCast.V4.ErrorKind.ResourceNotFound -> R.string.error_network;
      case FCast.V4.ErrorKind.UnsupportedFormat -> R.string.error_format;
      default -> R.string.error_other;
    }));
    Media m = playback.current();
    text(R.id.error_media, m.title() == null ? "" : m.title());
    if (!was) findViewById(hopeless ? R.id.close : R.id.retry).requestFocus();
  }

  // The panel

  private void showPanel() {
    if (menu.getVisibility() == View.VISIBLE) return;
    if (panel.getVisibility() != View.VISIBLE) {
      panel.setVisibility(View.VISIBLE);
      panel.setAlpha(0);
      timeline.requestFocus();
      times();
    }
    panel.animate().alpha(1).setDuration(160).withEndAction(null);
    // The top of the panel is only shade.
    raiseSubtitles(panel.getHeight() - panel.getPaddingTop() * 4 / 5);
    hideSoon();
  }

  private void raiseSubtitles(int by) {
    subtitles.setPadding(0, 0, 0, by);
    styled.setTranslationY(-by);
  }

  private void hideSoon() {
    main.removeCallbacks(hide);
    // Music has nothing else to show.
    if (shown != null && shown.getPlayWhenReady() && !music()) main.postDelayed(hide, HIDE_MS);
  }

  private void hidePanel() {
    main.removeCallbacks(hide);
    if (menu.getVisibility() == View.VISIBLE || panel.getVisibility() != View.VISIBLE) return;
    raiseSubtitles(0);
    panel.animate().alpha(0).setDuration(180).withEndAction(() -> panel.setVisibility(View.INVISIBLE));
  }

  private boolean panelShown() { return panel.getVisibility() == View.VISIBLE; }

  private void clock() {
    main.removeCallbacks(clock);
    if (panelShown()) times();
    offer();
    main.postDelayed(clock, 250);
  }

  private void times() {
    if (shown == null) return;
    long duration = shown.getDuration(), position = target >= 0 ? target : playback.position();
    boolean live = shown.isCurrentMediaItemLive();
    text(R.id.position, time(position));
    boolean known = !live && duration > 0;
    long left = known ? Math.max(0, duration - position) : 0;
    text(R.id.remaining, live ? getString(R.string.live) : known ? "\u2212" + time(left) : "");
    timeline.set(known ? Math.min(1, position / (float) duration) : 0, known ? shown.getBufferedPosition() / (float) duration : 0, target >= 0 ? TrackNames.join(time(target), named(Chapter.at(playback.chapters(), target))) : null);
    timeline.setChapters(playback.chapters(), duration);
    // The time being sought takes the place of the title.
    float fade = target >= 0 ? 0 : 1;
    if (header.getAlpha() != fade) header.setAlpha(fade);
    Format picture = playback.exo.getVideoFormat();
    String place = playback.queued() > 1 ? getString(R.string.place, shown.getCurrentMediaItemIndex() + 1, playback.queued()) : null;
    String ends = known && !music() ? getString(R.string.ends, DateFormat.getTimeFormat(this).format(new Date(System.currentTimeMillis() + (long) (left / shown.getPlaybackParameters().speed)))) : null;
    text(R.id.about, TrackNames.join(place, picture == null || music() ? null : TrackNames.picture(this, picture), ends));
  }

  private static String named(Chapter c) { return c != null && c.named() ? c.title().trim() : null; }

  // Skipping

  /** Offers to skip an intro: over the picture when it starts, and among the controls for as long as it lasts. */
  private void offer() {
    if (shown == null) return;
    List<Chapter> all = playback.chapters();
    Chapter c = playback.failure != null || target >= 0 ? null : Chapter.at(all, playback.position());
    if (c != null && !c.skippable(all)) c = null;
    long now = SystemClock.elapsedRealtime();
    if (!Objects.equals(c, skippable)) {
      skippable = c;
      skippableAt = now;
      if (c != null) {
        String label = c.label() != null ? c.label() : getString(switch (c.kind()) {
          case RECAP -> R.string.skip_recap;
          case CREDITS -> R.string.skip_credits;
          default -> R.string.skip_intro;
        });
        skip.setText(label);
        offer.setText(label);
      }
      if (c == null && skip.isFocused()) timeline.requestFocus();
      skip.setVisibility(c == null ? View.GONE : View.VISIBLE);
      focusOrder();
    }
    boolean show = c != null && now - skippableAt < OFFER_MS && !panelShown() && menu.getVisibility() != View.VISIBLE;
    if (show == (offer.getVisibility() == View.VISIBLE)) return;
    offer.setVisibility(show ? View.VISIBLE : View.GONE);
    if (show) offer.requestFocus();
  }

  private void skipChapter() {
    if (skippable == null) return;
    shown.seekTo(skippable.end());
    offer();
  }

  private static String time(long ms) {
    long s = Math.max(0, ms) / 1000;
    return s >= 3600 ? String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) : String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
  }

  private void text(int id, String s) {
    TextView t = findViewById(id);
    if (!s.contentEquals(t.getText())) t.setText(s);
  }

  // Tracks

  /** Shows what is chosen now. Left out when there is nothing to choose. */
  private void trackButton(TextView button, int name, int type, int atLeast) {
    List<Playback.Choice> tracks = playback.choices(type);
    String value = getString(R.string.off);
    for (int i = 0; i < tracks.size(); i++) if (tracks.get(i).selected() && tracks.get(i).supported()) value = TrackNames.title(this, tracks.get(i).format(), i);
    text(button.getId(), value);
    button.setContentDescription(getString(R.string.track_button, getString(name), value));
    boolean show = tracks.size() >= atLeast;
    if (!show && button.isFocused()) timeline.requestFocus();
    button.setVisibility(show ? View.VISIBLE : View.GONE);
  }

  private void openMenu(int type, View from) {
    LinearLayout options = findViewById(R.id.options);
    List<Playback.Choice> tracks = playback.choices(type);
    if (tracks.isEmpty()) return;
    options.removeAllViews();
    text(R.id.menu_title, getString(type == MediaTrackType.Audio ? R.string.audio : R.string.subtitles));
    View selected = null, first = null;
    if (type == MediaTrackType.Subtitle) first = option(options, getString(R.string.off), "", () -> playback.turnOff(type));
    for (int i = 0; i < tracks.size(); i++) {
      Playback.Choice c = tracks.get(i);
      String detail = TrackNames.detail(this, tracks, i);
      View v = option(options, TrackNames.title(this, c.format(), i), c.supported() ? detail : TrackNames.join(detail, getString(R.string.unsupported)), () -> playback.select(c));
      if (!c.supported()) {
        v.setFocusable(false);
        v.setAlpha(0.45f);
      } else if (c.selected()) {
        selected = v;
      } else if (first == null) {
        first = v;
      }
    }
    if (selected == null && type == MediaTrackType.Subtitle) selected = first;
    if (selected != null) selected.findViewById(R.id.option_check).setVisibility(View.VISIBLE);
    menuFrom = from;
    // The menu takes the panel's place.
    main.removeCallbacks(hide);
    panel.animate().alpha(0).setDuration(120).withEndAction(null);
    menu.setAlpha(0);
    menu.setTranslationX(panel.getPaddingEnd() / 2f);
    menu.setVisibility(View.VISIBLE);
    menu.animate().alpha(1).translationX(0).setDuration(180);
    View focus = selected != null ? selected : first;
    if (focus != null) focus.requestFocus();
  }

  private View option(LinearLayout options, String title, String detail, Runnable choose) {
    View v = getLayoutInflater().inflate(R.layout.option, options, false);
    v.<TextView>findViewById(R.id.option_title).setText(title);
    TextView more = v.findViewById(R.id.option_detail);
    more.setText(detail);
    more.setVisibility(detail.isEmpty() ? View.GONE : View.VISIBLE);
    v.findViewById(R.id.option_check).setVisibility(View.INVISIBLE);
    v.setOnClickListener(x -> {
      choose.run();
      closeMenu();
    });
    options.addView(v);
    return v;
  }

  private void closeMenu() {
    menu.setVisibility(View.GONE);
    if (menuFrom != null && menuFrom.getVisibility() == View.VISIBLE) menuFrom.requestFocus();
    else timeline.requestFocus();
    showPanel();
  }

  // The remote

  @Override public boolean dispatchKeyEvent(KeyEvent e) {
    if (shown == null || playback.exo != shown) return super.dispatchKeyEvent(e);
    int key = e.getKeyCode();
    boolean down = e.getAction() == KeyEvent.ACTION_DOWN, first = down && e.getRepeatCount() == 0;
    if (playback.failure != null) return super.dispatchKeyEvent(e);
    if (menu.getVisibility() == View.VISIBLE) return super.dispatchKeyEvent(e);

    switch (key) {
      case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_SPACE: if (first) toggle(); return true;
      case KeyEvent.KEYCODE_MEDIA_PLAY: if (first) { shown.play(); showPanel(); } return true;
      case KeyEvent.KEYCODE_MEDIA_PAUSE: if (first) { shown.pause(); showPanel(); } return true;
      case KeyEvent.KEYCODE_MEDIA_STOP: if (first) playback.stop(); return true;
      case KeyEvent.KEYCODE_MEDIA_NEXT: if (first) playback.skip(1); return true;
      case KeyEvent.KEYCODE_MEDIA_PREVIOUS: if (first) playback.skip(-1); return true;
      case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD: if (down) seekBy(1, e.getRepeatCount()); return true;
      case KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD: if (down) seekBy(-1, e.getRepeatCount()); return true;
      case KeyEvent.KEYCODE_CAPTIONS: if (first) { showPanel(); openMenu(MediaTrackType.Subtitle, subtitle); } return true;
      case KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK: if (first) { showPanel(); openMenu(MediaTrackType.Audio, audio); } return true;
      default:
    }
    boolean center = key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER || key == KeyEvent.KEYCODE_NUMPAD_ENTER;
    boolean left = key == KeyEvent.KEYCODE_DPAD_LEFT, right = key == KeyEvent.KEYCODE_DPAD_RIGHT;
    if (!panelShown() || timeline.isFocused()) {
      if (center) {
        if (first && !panelShown() && offer.getVisibility() == View.VISIBLE) skipChapter();
        else if (first) toggle();
        return true;
      }
      if (left || right) { if (down) seekBy(right ? 1 : -1, e.getRepeatCount()); return true; }
      if (!panelShown() && (key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_DOWN || key == KeyEvent.KEYCODE_MENU)) {
        if (first) showPanel();
        return true;
      }
    }
    if (panelShown()) hideSoon();
    return super.dispatchKeyEvent(e);
  }

  @SuppressWarnings("deprecation")
  @Override public void onBackPressed() {
    if (menu.getVisibility() == View.VISIBLE) closeMenu();
    else if (panelShown() && shown != null && shown.isPlaying() && !playback.choices(MediaTrackType.Video).isEmpty()) hidePanel();
    else if (playback != null) playback.stop();
    else super.onBackPressed();
  }

  private void toggle() {
    if (shown.getPlayWhenReady()) shown.pause();
    else shown.play();
    flash(shown.getPlayWhenReady() ? R.drawable.play : R.drawable.pause);
    showPanel();
  }

  private void flash(int icon) {
    if (music()) return;
    flash.setImageResource(icon);
    flash.animate().cancel();
    flash.setAlpha(1f);
    flash.setScaleX(0.9f);
    flash.setScaleY(0.9f);
    flash.animate().alpha(0).scaleX(1.15f).scaleY(1.15f).setStartDelay(150).setDuration(350);
  }

  /** Moves 10 seconds a press, faster the longer the key is held. The video follows when the key rests. */
  private void seekBy(int direction, int repeats) {
    if (!shown.isCurrentMediaItemSeekable()) {
      showPanel();
      return;
    }
    long step = repeats < 10 ? 10_000 : repeats < 30 ? 30_000 : 60_000;
    if (target < 0) target = shown.getCurrentPosition();
    target = Math.max(0, target + direction * step);
    if (shown.getDuration() != C.TIME_UNSET) target = Math.min(target, Math.max(0, shown.getDuration() - 1000));
    showPanel();
    times();
    main.removeCallbacks(seek);
    main.postDelayed(seek, SEEK_MS);
  }

  private void commitSeek() {
    if (shown == null || target < 0) return;
    shown.seekTo(target);
    target = -1;
  }
}
