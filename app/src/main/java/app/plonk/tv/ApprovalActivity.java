package app.plonk.tv;

import android.app.Activity;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;
import app.plonk.tv.fcast.Receiver;
import app.plonk.tv.fcast.Sender;

/** Asks whether a new sender may use the TV, over whatever is on screen. */
public class ApprovalActivity extends Activity {
  /** Long enough that a press meant for the film underneath doesn't answer the question. */
  private static final long SETTLE_MS = 700;

  private Sender shown;
  private long since;

  @Override protected void onCreate(Bundle state) {
    super.onCreate(state);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    setContentView(R.layout.approval);
    answers(R.id.allow, Receiver.Answer.ALLOW);
    answers(R.id.not_now, Receiver.Answer.NOT_NOW);
    answers(R.id.block, Receiver.Answer.BLOCK);
  }

  private void answers(int button, Receiver.Answer answer) {
    findViewById(button).setOnClickListener(v -> { if (shown != null && ReceiverService.running != null) ReceiverService.running.answer(shown, answer); });
  }

  @Override protected void onResume() {
    super.onResume();
    ReceiverService.onChange = this::update;
    update();
  }

  @Override protected void onPause() {
    super.onPause();
    ReceiverService.onChange = null;
  }

  @Override protected void onStop() {
    super.onStop();
    ReceiverService.tidySoon();
  }

  private void update() {
    ReceiverService service = ReceiverService.running;
    if (service == null || service.asking.isEmpty()) {
      finish();
      return;
    }
    Sender next = service.asking.iterator().next();
    if (next.equals(shown)) return;
    shown = next;
    since = SystemClock.uptimeMillis();
    this.<TextView>findViewById(R.id.title).setText(getString(R.string.ask_title, next.label()));
    String from = next.app().isEmpty() || next.app().equals(next.label()) ? next.address() : next.app() + ", " + next.address();
    this.<TextView>findViewById(R.id.help).setText(getString(R.string.ask_help, from));
    View first = findViewById(R.id.not_now);
    first.requestFocus();
  }

  @Override public boolean dispatchKeyEvent(KeyEvent e) {
    return SystemClock.uptimeMillis() - since < SETTLE_MS || super.dispatchKeyEvent(e);
  }

  @SuppressWarnings("deprecation")
  @Override public void onBackPressed() {
    if (shown != null && ReceiverService.running != null) ReceiverService.running.answer(shown, Receiver.Answer.NOT_NOW);
    else super.onBackPressed();
  }
}
