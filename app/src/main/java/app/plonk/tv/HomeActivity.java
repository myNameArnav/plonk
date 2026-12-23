package app.plonk.tv;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import app.plonk.tv.fcast.Receiver;
import app.plonk.tv.fcast.Sender;
import java.net.Inet4Address;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.Collections;

/** The idle screen: the TV's name, whether it is ready, and the devices it knows. */
public class HomeActivity extends Activity {
  private LinearLayout list;
  private View listPanel;

  @Override protected void onCreate(Bundle state) {
    super.onCreate(state);
    setContentView(R.layout.home);
    list = findViewById(R.id.list);
    listPanel = findViewById(R.id.list_panel);
    findViewById(R.id.senders).setOnClickListener(v -> {
      showList(listPanel.getVisibility() != View.VISIBLE);
      if (listPanel.getVisibility() == View.VISIBLE && list.getChildAt(0).isFocusable()) list.getChildAt(0).requestFocus();
    });
    findViewById(R.id.open).setOnClickListener(v -> {
      try {
        startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
      } catch (ActivityNotFoundException e) {
        text(R.id.help, getString(R.string.allow_open_manual));
      }
    });
    ReceiverService.start(this);
  }

  private void showList(boolean show) {
    listPanel.setVisibility(show ? View.VISIBLE : View.GONE);
    findViewById(R.id.ball).animate().alpha(show ? 0.25f : 1).setDuration(160);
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

  @SuppressWarnings("deprecation")
  @Override public void onBackPressed() {
    if (listPanel.getVisibility() == View.VISIBLE) {
      showList(false);
      findViewById(R.id.senders).requestFocus();
    } else {
      super.onBackPressed();
    }
  }

  private void update() {
    ReceiverService service = ReceiverService.running;
    ReceiverService.Status status = service == null ? ReceiverService.Status.STARTING : service.status();
    boolean mayOpen = Build.VERSION.SDK_INT < 29 || Settings.canDrawOverlays(this);
    text(R.id.name, ReceiverService.deviceName(this));
    text(R.id.about, getString(R.string.about, BuildConfig.VERSION_NAME, address()));
    findViewById(R.id.open).setVisibility(mayOpen ? View.GONE : View.VISIBLE);
    boolean good = true;
    switch (status) {
      case STARTING -> { text(R.id.status, getString(R.string.starting)); text(R.id.help, ""); }
      case READY -> {
        text(R.id.status, getString(R.string.ready));
        text(R.id.help, getString(mayOpen ? R.string.ready_help : R.string.allow_open_help));
      }
      case OFFLINE -> { good = false; text(R.id.status, getString(R.string.offline)); text(R.id.help, getString(R.string.offline_help)); }
      case PORT_TAKEN -> { good = false; text(R.id.status, getString(R.string.port_taken, Receiver.PORT)); text(R.id.help, getString(R.string.port_taken_help)); }
      case FAILED -> { good = false; text(R.id.status, getString(R.string.failed_start)); text(R.id.help, ""); }
    }
    this.<TextView>findViewById(R.id.status).setTextColor(getColor(good ? R.color.brand : R.color.problem));
    listSenders(service);
  }

  private void listSenders(ReceiverService service) {
    boolean focused = list.hasFocus();
    list.removeAllViews();
    if (service != null) {
      for (Sender s : service.access.allowed()) row(service, s, R.string.sender_allowed);
      for (Sender s : service.access.blocked()) row(service, s, R.string.sender_blocked);
    }
    if (list.getChildCount() == 0) {
      TextView none = new TextView(this, null, 0, R.style.Body);
      none.setText(R.string.no_senders);
      int space = getResources().getDimensionPixelSize(R.dimen.card_space);
      none.setPadding(space, 0, space, space);
      list.addView(none);
      if (focused) findViewById(R.id.senders).requestFocus();
    } else if (focused) {
      list.getChildAt(0).requestFocus();
    }
  }

  private void row(ReceiverService service, Sender s, int state) {
    View row = getLayoutInflater().inflate(R.layout.option, list, false);
    row.<TextView>findViewById(R.id.option_title).setText(s.label());
    row.findViewById(R.id.option_check).setVisibility(View.GONE);
    TextView detail = row.findViewById(R.id.option_detail);
    detail.setText(state);
    row.setOnClickListener(v -> {
      if (detail.getText().toString().equals(getString(state))) detail.setText(R.string.forget);
      else service.forget(s);
    });
    row.setOnFocusChangeListener((v, has) -> { if (!has) detail.setText(state); });
    list.addView(row);
  }

  private void text(int id, String s) { this.<TextView>findViewById(id).setText(s); }

  /** For senders that can't find the TV by name. */
  private static String address() {
    try {
      for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
        if (n.isLoopback() || n.isVirtual() || n.isPointToPoint() || !n.isUp()) continue;
        for (InterfaceAddress a : n.getInterfaceAddresses())
          if (a.getAddress() instanceof Inet4Address) return a.getAddress().getHostAddress();
      }
    } catch (SocketException e) {
      // Shown as unknown.
    }
    return "–";
  }
}
