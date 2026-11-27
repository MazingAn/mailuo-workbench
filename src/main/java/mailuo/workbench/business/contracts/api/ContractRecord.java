package mailuo.workbench.business.contracts.api;

/** 合同登记簿的业务记录。客户关系由 customerId 唯一确定。 */
public record ContractRecord(String id, String number, String title, String customerId, long version) {
  public ContractRecord {
    if (id == null || !id.matches("[a-zA-Z0-9_-]{1,128}"))
      throw new IllegalArgumentException("请填写有效的合同标识");
    if (customerId == null || !customerId.matches("[a-zA-Z0-9_-]{1,128}"))
      throw new IllegalArgumentException("请填写有效的客户标识");
    number = text(number, 128, "合同编号");
    title = text(title, 200, "合同标题");
    if (version < 1) throw new IllegalArgumentException("合同记录版本无效");
  }

  private static String text(String value, int limit, String field) {
    if (value == null || value.isBlank() || value.strip().length() > limit
        || value.strip().codePoints().anyMatch(Character::isISOControl))
      throw new IllegalArgumentException("请核对" + field);
    return value.strip();
  }
}
