package mailuo.workbench.business.invoices.api;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;

/** 发票资料登记；登记、作废与合同付款事实分别保存。金额用十进制定点字符串传输。 */
public final class InvoiceFile {
  private InvoiceFile() {}
  public enum Direction { SALES, PURCHASE }
  public enum Status { DRAFT, RECORDED, VOIDED }
  public static final class Missing extends RuntimeException {}
  public record Links(String customerId,String contractId,String projectId) {
    public Links { customerId=id(customerId);contractId=id(contractId);projectId=id(projectId); }
  }
  public record Data(Direction direction,boolean credit,String invoiceNumber,String invoiceCode,String issuedOn,
      String seller,String buyer,String netAmount,String taxAmount,String grossAmount,String currency,String notes,Links links) {
    public Data {
      if(direction==null)throw new IllegalArgumentException("请选择销售或采购发票");
      invoiceNumber=text(invoiceNumber,64);invoiceCode=text(invoiceCode,32);seller=text(seller,200);buyer=text(buyer,200);notes=text(notes,4000);
      issuedOn=text(issuedOn,10);if(issuedOn!=null)try{if(!LocalDate.parse(issuedOn).toString().equals(issuedOn))throw new IllegalArgumentException();}catch(RuntimeException failure){throw new IllegalArgumentException("开票日期须为有效的YYYY-MM-DD日期");}
      currency=Objects.requireNonNullElse(text(currency,3),"CNY").toUpperCase(Locale.ROOT);if(!currency.matches("[A-Z]{3}"))throw new IllegalArgumentException("币种须为三位代码");
      netAmount=money(netAmount,credit);taxAmount=money(taxAmount,credit);grossAmount=money(grossAmount,credit);
      if(netAmount!=null&&taxAmount!=null&&grossAmount!=null&&new BigDecimal(netAmount).add(new BigDecimal(taxAmount)).compareTo(new BigDecimal(grossAmount))!=0)throw new IllegalArgumentException("不含税金额加税额必须等于价税合计");
      if(links==null)links=new Links(null,null,null);
    }
    public List<String> missing(){var result=new ArrayList<String>();if(invoiceNumber==null)result.add("发票号码");if(issuedOn==null)result.add("开票日期");if(seller==null)result.add("销售方");if(buyer==null)result.add("购买方");if(netAmount==null)result.add("不含税金额");if(taxAmount==null)result.add("税额");if(grossAmount==null||new BigDecimal(grossAmount).signum()==0)result.add("非零价税合计");if(links.customerId()==null)result.add("关联客户");return List.copyOf(result);}
  }
  public record Attachment(String id,String filename,long bytes,String sha256,String uploadedBy,Instant uploadedAt) {}
  public record Entry(String id,long version,String organizationId,String ownerId,Data data,Status status,List<Attachment> attachments,
      String createdBy,Instant createdAt,String updatedBy,Instant updatedAt,String confirmedBy,Instant confirmedAt,String voidReason) {
    public Entry { attachments=List.copyOf(attachments); }
  }
  public record Save(long version,String organizationId,Data data,boolean confirm) {}
  public record VoidInput(long version,String reason) {}
  public record Source(String kind,String id,String title,long version,String customerId,List<String> contractIds,boolean available) {
    public Source { contractIds=List.copyOf(contractIds); }
  }
  public record View(Entry invoice,List<Source> sources,List<String> issues,boolean canManage,boolean canConfirm) {
    public View { sources=List.copyOf(sources);issues=List.copyOf(issues); }
  }
  public record Page(List<Entry> items,int nextOffset,boolean hasMore) { public Page { items=List.copyOf(items); } }
  public record Organization(String id,String name,boolean canManage,boolean canConfirm) {}
  public record Context(List<Organization> organizations) {public Context{organizations=List.copyOf(organizations);}}
  public static String id(String value){var result=text(value,128);if(result!=null&&!result.matches("[A-Za-z0-9_-]+"))throw new IllegalArgumentException("关联资料标识无效");return result;}
  public static String text(String value,int limit){if(value==null||value.isBlank())return null;var result=value.strip();if(result.length()>limit||result.chars().anyMatch(c->Character.isISOControl(c)&&c!='\n'&&c!='\r'&&c!='\t'))throw new IllegalArgumentException("内容过长或含无效字符");return result;}
  private static String money(String input,boolean credit){if(input==null||input.isBlank())return null;try{if(!input.strip().matches("-?\\d{1,14}(\\.\\d{1,2})?"))throw new IllegalArgumentException();var value=new BigDecimal(input.strip());if(value.scale()>2||value.precision()>18||(!credit&&value.signum()<0)||(credit&&value.signum()>0))throw new IllegalArgumentException();return value.setScale(2).toPlainString();}catch(RuntimeException failure){throw new IllegalArgumentException("金额最多两位小数；普通票为非负，红字票为非正");}}
}
