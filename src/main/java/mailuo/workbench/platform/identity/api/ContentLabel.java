package mailuo.workbench.platform.identity.api;

/** 线索按最小授权项区分，大类只用于展示。 */
public enum ContentLabel {
  FINANCE("财务", "财务"),
  TECHNICAL("技术", "技术"),
  CUSTOMER_LEAD("线索", "客户线索"),
  BUSINESS_LEAD("线索", "商务线索"),
  MARKET_LEAD("线索", "市场线索");

  private final String groupName;
  private final String displayName;

  ContentLabel(String groupName, String displayName) {
    this.groupName = groupName;
    this.displayName = displayName;
  }

  public String groupName() {
    return groupName;
  }

  public String displayName() {
    return displayName;
  }
}
