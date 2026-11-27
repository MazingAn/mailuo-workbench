package mailuo.workbench.business.contracts.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import mailuo.workbench.business.contracts.api.ContractIntake.Clause;
import org.junit.jupiter.api.Test;

class ContractIntakeFactsTests {
  @Test
  void usesAttachmentsAndKeepsOnlyExplicitObligationsAndPaymentStages() {
    var source = mailuo.workbench.business.contracts.adapter.out.document.DocumentFixtures.analyzePages(Map.of(
        1, """
            合同编号：QA-406
            签订日期：2021.6.8
            采购方（甲方）
            研制单位（乙方）
            单位名称
            甲方：示例采购集团 乙方：示例交付有限公司
            合同签署15日内，由乙方组织合同项目技术方案评审。
            乙方应于合同签订后6个月内完成系统整体调试与交付。
            乙方交付后15个工作日内甲方组织验收。
            质保期为接收单位验收合格后6年。
            验收合格后双方签署验收合格证书。
            甲方可能逾期付款，乙方有权根据损失索赔。
            合同签订生效之日起15天内，按合同总金额支付30%的预付款；
            交付验收合格后15天内，甲方支付65%；
            剩余5%作为质量保证金，验收合格满一年，一次性结清。
            """,
        2, """
            附件二：
            技术协议
            （1）功能要求
            1
            库存管理
            2
            派车审批2.提供车辆日程审核界面。
            （2）技术要求
            """,
        3, """
            附件三：
            系统交付清单
            1后台系统服务端源代码
            2后台系统桌面客户端
            3后台系统用户手册
            4教学样片
            个40
            """,
        4, "附件四：\n乙方：示例交付有限（盖章）司"), List.of(), true);
    var compact = ContractIntakeFacts.compact(source).content();

    assertEquals(List.of("示例采购集团"), ContractPartyNames.extract(source.batches()));
    assertEquals(List.of("示例交付有限公司"), ContractPartyNames.extractPartyB(source.batches()));
    assertEquals(3, compact.summary().lines().count());
    assertTrue(compact.summary().contains("库存管理、派车审批"));
    assertTrue(compact.summary().contains("服务端、桌面客户端、源代码、用户手册"));
    assertTrue(compact.summary().contains("40个教学样片"));
    assertFalse(compact.summary().contains("质保"));
    assertTrue(compact.technicalExcerpt().contains("## 功能要求 【第2页】\n- 库存管理\n- 派车审批"));
    assertTrue(compact.technicalExcerpt().contains("## 交付清单 【第3页】"));
    assertEquals("第2页、第3页", compact.technicalSource());
    assertTrue(compact.deliveryCycle().contains("合同签订后6个月内"));
    assertEquals(List.of("技术方案评审", "系统交付", "验收", "质保到期"), compact.milestones().stream().map(Clause::text).toList());
    assertEquals("2021-06-23", compact.milestones().getFirst().plannedOn());
    assertEquals("2021-12-08", compact.milestones().get(1).plannedOn());
    assertEquals("交付后15个工作日内", compact.milestones().get(2).due());
    assertNull(compact.milestones().get(2).plannedOn());
    assertEquals("验收合格后6年", compact.milestones().getLast().due());
    assertEquals(List.of("预付款 · 30%", "验收款 · 65%", "质保金 · 5%"), compact.payments().stream().map(Clause::text).toList());
    assertEquals("2021-06-23", compact.payments().getFirst().plannedOn());
    assertTrue(compact.milestones().stream().allMatch(row -> row.actualOn() == null));
    assertTrue(compact.payments().stream().allMatch(row -> row.actualOn() == null));
  }
}
