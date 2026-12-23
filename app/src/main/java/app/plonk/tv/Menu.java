package app.plonk.tv;

import android.app.Activity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** The card with a list to choose from. A choice closes it, unless it leads to another list. */
final class Menu {
  private final Activity activity;
  private final View card;
  private final LinearLayout options;
  private final Runnable closed;
  private Runnable back;
  private View chosen, first;

  Menu(Activity a, Runnable closed) {
    activity = a;
    card = a.findViewById(R.id.menu);
    options = a.findViewById(R.id.options);
    this.closed = closed;
  }

  boolean isOpen() { return card.getVisibility() == View.VISIBLE; }

  /** Begins a new list. The Back key runs {@code back}, or closes the menu if that is null. */
  void start(String title, Runnable back) {
    this.back = back;
    options.removeAllViews();
    chosen = first = null;
    activity.<TextView>findViewById(R.id.menu_title).setText(title);
  }

  /** Something to choose. Null means it can't be. */
  void add(String title, String detail, boolean isChosen, Runnable choose) {
    View v = row(title, detail);
    if (choose == null) {
      v.setFocusable(false);
      v.setAlpha(0.45f);
      return;
    }
    if (first == null) first = v;
    if (isChosen) {
      chosen = v;
      v.findViewById(R.id.option_check).setVisibility(View.VISIBLE);
    }
    v.setOnClickListener(x -> {
      choose.run();
      close();
    });
  }

  /** Leads somewhere else: to another list, or out of the menu. */
  void addLink(String title, String detail, boolean from, Runnable open) {
    View v = row(title, detail);
    if (first == null) first = v;
    if (from) chosen = v;
    v.setOnClickListener(x -> open.run());
  }

  private View row(String title, String detail) {
    View v = activity.getLayoutInflater().inflate(R.layout.option, options, false);
    v.<TextView>findViewById(R.id.option_title).setText(title);
    TextView more = v.findViewById(R.id.option_detail);
    more.setText(detail);
    more.setVisibility(detail.isEmpty() ? View.GONE : View.VISIBLE);
    v.findViewById(R.id.option_check).setVisibility(View.INVISIBLE);
    options.addView(v);
    return v;
  }

  void show() {
    if (!isOpen()) {
      card.setAlpha(0);
      card.setTranslationX(28 * activity.getResources().getDisplayMetrics().density);
      card.setVisibility(View.VISIBLE);
      card.animate().alpha(1).translationX(0).setDuration(180);
    }
    View focus = chosen != null ? chosen : first;
    if (focus != null) focus.requestFocus();
  }

  void back() {
    if (back != null) back.run();
    else close();
  }

  void close() {
    hide();
    closed.run();
  }

  /** Closes it without going back to the controls. */
  void hide() { card.setVisibility(View.GONE); }
}
