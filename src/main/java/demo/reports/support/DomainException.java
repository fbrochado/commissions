package demo.reports.support;

/** A rule said no. GraphQL turns it into a UserError, SOAP into a declared fault. */
public class DomainException extends RuntimeException {
  public enum Code { VALIDATION, NOT_FOUND, PERIOD_CLOSED, PERIOD_ORDER, ALREADY_CANCELLED, NOT_CALCULATED }

  private final Code code;
  private final String field;

  public DomainException(Code code, String message, String field) {
    super(message);
    this.code = code;
    this.field = field;
  }

  public static DomainException validation(String field, String message) {
    return new DomainException(Code.VALIDATION, message, field);
  }

  public static DomainException notFound(String field, String what, String id) {
    return new DomainException(Code.NOT_FOUND, what + " " + id + " does not exist", field);
  }

  public Code code() { return code; }

  /** The input field at fault, or null. */
  public String field() { return field; }
}
