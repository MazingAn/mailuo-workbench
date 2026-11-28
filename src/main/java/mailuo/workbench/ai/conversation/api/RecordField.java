package mailuo.workbench.ai.conversation.api;

import java.util.Arrays;
import java.util.Optional;

/** Stable keys for individually verifiable fields of an authorized business record. */
public enum RecordField {
  PROGRESS("pct", "PROJECT"), BLOCKED_STEPS("block", "PROJECT"), BLOCKED_NOTES("notes", "PROJECT"),
  PAYMENT("pay", "CONTRACT"), ADVANCE_PAYMENT("adv", "CONTRACT"), FIRST_PAYMENT("first", "CONTRACT"),
  FINAL_PAYMENT("bal", "CONTRACT"), LINKED_PROJECTS("links", "CONTRACT"),
  SIGNING_CUSTOMER("signer", "CONTRACT"), CUSTOMER_IDENTITY("identity", "CUSTOMER");

  private final String key;
  private final String kind;
  RecordField(String key, String kind) { this.key = key; this.kind = kind; }
  public String key() { return key; }
  public String kind() { return kind; }
  public static Optional<RecordField> fromKey(String key) {
    return Arrays.stream(values()).filter(field -> field.key.equals(key)).findFirst();
  }
}
