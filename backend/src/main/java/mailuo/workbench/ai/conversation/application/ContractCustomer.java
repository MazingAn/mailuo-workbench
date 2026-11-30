package mailuo.workbench.ai.conversation.application;

import java.util.List;
import mailuo.workbench.platform.identity.api.Actor;

/** A CRM identity checked by the workstation. A sound-alike is a conditional read, never a recorded alias. */
public record ContractCustomer(String id, Role role, String spelling) {
  public boolean tentative() { return !spelling.isEmpty(); }
  public enum Role { REGISTERED_OR_AFFILIATED, DIRECT, AFFILIATED_COMPANY, COMPANY_CONTACT }
  public record Identity(String id, String name, String number) {}
  public record Mention(String literal, String id, String matchKind) {
    public boolean valid(String prompt) {
      return literal != null && !literal.isBlank() && literal.length() <= 64 && prompt.contains(literal)
          && literal.chars().noneMatch(Character::isISOControl) && id != null && id.matches("[a-zA-Z0-9_-]{1,128}")
          && matchKind != null && List.of("EXACT","ALIAS","HOMOPHONE","NEAR_PHONETIC").contains(matchKind);
    }
    Suggestion suggestion() { return new Suggestion(id, matchKind); }
  }
  public record Suggestion(String id, String matchKind) {}
  public record Lookup(String literal, Role role, ContractRegisterQuestion query) {}
  public interface Directory {
    List<Identity> exact(Actor actor, String literal);
    Identity visible(Actor actor, String id);
  }

  public ContractCustomer {
    if (id == null || !id.matches("[a-zA-Z0-9_-]{1,128}") || role == null || spelling == null || spelling.length() > 64 || spelling.chars().anyMatch(Character::isISOControl)) throw new IllegalArgumentException("客户标识无效");
  }
  String key() { return role.name() + "~" + id + "~" + (tentative() ? java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(spelling.getBytes(java.nio.charset.StandardCharsets.UTF_8)) : "0"); }
  static ContractCustomer decode(String role, String id, String tentative) {
    String spelling = tentative.equals("0") ? "" : new String(java.util.Base64.getUrlDecoder().decode(tentative), java.nio.charset.StandardCharsets.UTF_8);
    return new ContractCustomer(id, Role.valueOf(role), spelling);
  }
}
