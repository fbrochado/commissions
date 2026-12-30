package demo.reports.domain;

import demo.reports.support.DomainException;

final class Text {
  private Text() {}

  /** Trims, and refuses empty, too long, or the one character PostgreSQL can't store. */
  static String clean(String value, String field, int max) {
    String text = value == null ? "" : value.strip();
    if (text.isEmpty()) throw DomainException.validation(field, "Must not be empty");
    if (text.length() > max) throw DomainException.validation(field, "Must be at most " + max + " characters");
    if (text.indexOf('\0') >= 0) throw DomainException.validation(field, "Contains a character that isn't allowed");
    return text;
  }

  /** The format of every idempotency key. Kept as sent, because trimming could make two keys one. */
  static void checkKey(String key) {
    if (key == null || key.isBlank() || key.length() > 100 || key.indexOf('\0') >= 0) {
      throw DomainException.validation("idempotencyKey", "Must be 1 to 100 characters");
    }
  }
}
