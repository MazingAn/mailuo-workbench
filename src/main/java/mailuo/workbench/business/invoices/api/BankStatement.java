package mailuo.workbench.business.invoices.api;

import java.util.*;

/** Bank statement values stay textual until a row has been checked by the workstation. */
public final class BankStatement {
  private BankStatement() {}
  public record Row(int rowNumber,String bookedOn,String reference,String direction,String counterparty,
      String currency,String amount,String notes) {}
  public record Input(String organizationId,String sourceName,List<Row> rows) {
    public Input {
      organizationId = FinanceLedger.requiredId(organizationId);
      sourceName = InvoiceFile.text(sourceName,255);
      if (sourceName == null || sourceName.contains("/") || sourceName.contains("\\") ||
          sourceName.chars().anyMatch(Character::isISOControl)) throw new IllegalArgumentException("请提供原文件名");
      if (rows == null || rows.isEmpty() || rows.size() > 500) throw new IllegalArgumentException("每批须包含1到500条流水");
      var rowNumbers = new HashSet<Integer>();
      long characters = 0;
      for (var row : rows) {
        if (row == null || row.rowNumber() < 1 || row.rowNumber() > 1048576 || !rowNumbers.add(row.rowNumber()))
          throw new IllegalArgumentException("原表行号无效或重复");
        for (var field : Arrays.asList(row.bookedOn(),row.reference(),row.direction(),row.counterparty(),
            row.currency(),row.amount(),row.notes())) if (field != null) characters += field.length();
        if (characters > 1_000_000) throw new IllegalArgumentException("本批文字过长，请分开导入");
      }
      rows = List.copyOf(rows);
    }
  }
  public enum State { PREVIEW, BLOCKED, PROCESSING, PARTIAL, COMPLETED }
  public enum Status { NEW, DUPLICATE, INVALID, CONFLICT, IMPORTED }
  public record ResultRow(int rowNumber,Status status,String message,String flowId,Integer duplicateOfRow,Row input) {}
  public record Report(String batchId,String organizationId,String sourceName,State state,boolean canConfirm,List<ResultRow> rows) {}
}
