package mailuo.workbench.business.workforce.api;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import java.time.Instant;
import java.util.List;
import mailuo.workbench.business.crm.api.MarketCustomerAccess.Customer;

public final class MarketFollowUp {
  private MarketFollowUp() {}

  public interface StrictInput {
    @JsonAnySetter default void rejectUnknown(String field, Object ignored) {
      throw new IllegalArgumentException("跟进登记包含不支持的字段");
    }
  }

  public record Input(String customerId, String requestId, String subject, String outcome, String nextStep,
                      String taskId) implements StrictInput {
    public Input {
      if (customerId == null || !customerId.matches("[a-zA-Z0-9_-]{1,128}"))
        throw new IllegalArgumentException("请指定有效客户");
      if (requestId == null || !requestId.matches("[a-zA-Z0-9_-]{1,128}"))
        throw new IllegalArgumentException("请提供有效的请求编号");
      subject = text(subject, 200);
      outcome = text(outcome, 2000);
      nextStep = text(nextStep, 2000);
      taskId = text(taskId, 256);
      if (subject == null) throw new IllegalArgumentException("请填写跟进事项主题");
      if (outcome == null && nextStep == null) throw new IllegalArgumentException("请填写沟通结果或下一步");
    }

    private static String text(String value, int max) {
      if (value == null || value.isBlank()) return null;
      value = value.strip();
      if (value.length() > max) throw new IllegalArgumentException("输入超出 " + max + " 个字符");
      return value;
    }
  }

  public record Item(String id, String customerId, String subject, String outcome, String nextStep,
                     String taskId, String recordedBy, Instant recordedAt) {
    public Item withoutTask() {
      return new Item(id, customerId, subject, outcome, nextStep, null, recordedBy, recordedAt);
    }
  }

  public record Page(Customer customer, List<Item> items, boolean hasMore) {
    public Page { items = List.copyOf(items); }
  }

  /** 客户维护者可查阅业务跟进，任务关联仍归登记人的任务视图管理。 */
  public record CustomerItem(String id, String customerId, String subject, String outcome, String nextStep,
                             String recordedBy, String recordedByName, Instant recordedAt) {}

  public record CustomerPage(List<CustomerItem> items, boolean hasMore) {
    public CustomerPage { items = List.copyOf(items); }
  }

  public static int pageOffset(int page, int size) {
    if (size < 1 || size > 100 || page < 0 || (long) page * size > 1_000_000)
      throw new IllegalArgumentException("请使用有效页码，每页查询 1 至 100 条跟进");
    return page * size;
  }
}
