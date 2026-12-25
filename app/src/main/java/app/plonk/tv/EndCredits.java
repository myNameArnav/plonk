package app.plonk.tv;

/** Notices when a video gets to its closing credits by itself. Whoever went there by hand wants to see them. Times are in milliseconds. */
final class EndCredits {
  /** It has been before the credits, so it wasn't started in them. */
  private boolean before;
  private boolean stays;

  /** Another video starts. */
  void reset() { before = stays = false; }

  /**
   * To be asked all the time while a video plays.
   *
   * @param credits where they begin, or -1
   * @param wentTo where someone last went by hand, or -1
   */
  boolean reached(long position, long credits, long wentTo) {
    if (credits < 0) return false;
    if (position < credits) {
      before = true;
      return false;
    }
    if (!before || wentTo >= credits) stays = true;
    return !stays;
  }
}
