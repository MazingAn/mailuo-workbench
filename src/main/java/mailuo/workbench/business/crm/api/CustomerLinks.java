package mailuo.workbench.business.crm.api;

/** 客户主档在目录写锁内检查仍引用客户的人员、跟进及合同。 */
@FunctionalInterface
public interface CustomerLinks {
  boolean hasLinks(String customerId);
}
