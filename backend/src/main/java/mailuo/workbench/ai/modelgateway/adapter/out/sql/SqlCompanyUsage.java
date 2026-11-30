package mailuo.workbench.ai.modelgateway.adapter.out.sql;

import java.sql.*;
import java.time.LocalDate;
import java.util.*;
import mailuo.workbench.ai.modelgateway.api.ModelAccounting.*;

final class SqlCompanyUsage {
  private SqlCompanyUsage() {}
  static List<Row> read(Connection c,Range range) throws SQLException {
    var result = new ArrayList<Row>();
    try (var q = c.prepareStatement("""
        select (m.occurred_at at time zone 'Asia/Shanghai')::date as day,m.person_id,
           case when m.meeting_operation is not null then 'MEETING_' || m.meeting_operation
                else coalesce(m.work_type,'HISTORICAL_UNCLASSIFIED') end as work,
           case when m.meeting_operation is null then 'PERSONAL' else 'MEETING_POOL' end as funding,
           case when d.call_id is null then 'GATEWAY' else 'DESKTOP_RECEIPT' end as source,
           m.currency,count(*) as calls,
           coalesce(sum(m.input_tokens) filter (where m.reported),0) as input,
           coalesce(sum(m.output_tokens) filter (where m.reported),0) as output,
           coalesce(sum(m.reserved_tokens) filter (where not m.reported),0) as held,
           coalesce(sum(m.cost) filter (where m.reported),0) as cost,
           count(*) filter (where m.reported and m.cost is null) as unpriced,
           count(*) filter (where not m.reported) as unreported
        from model_calls m left join model_desktop_calls d on d.call_id=m.id
        where m.occurred_at >= (?::date::timestamp at time zone 'Asia/Shanghai')
          and m.occurred_at < ((?::date + 1)::timestamp at time zone 'Asia/Shanghai')
        group by 1,2,3,4,5,6 order by 1 desc,2,3,4,5,6
        """)) {
      q.setObject(1,range.from()); q.setObject(2,range.to());
      try (var rs = q.executeQuery()) {
        while (rs.next()) {
          var input = rs.getLong("input"); var output = rs.getLong("output");
          result.add(new Row(rs.getObject("day",LocalDate.class),rs.getString("person_id"),null,
              rs.getString("work"),rs.getString("funding"),rs.getString("source"),rs.getString("currency"),
              rs.getLong("calls"),input,output,input+output,rs.getLong("held"),
              rs.getBigDecimal("cost").toPlainString(),rs.getLong("unpriced"),rs.getLong("unreported")));
        }
      }
    }
    return List.copyOf(result);
  }
}
