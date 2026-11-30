package mailuo.workbench.business.projects;

import static org.junit.jupiter.api.Assertions.*;
import java.time.Instant;
import java.util.Map;
import mailuo.workbench.business.projects.api.ProjectDesign.Document;
import mailuo.workbench.business.projects.domain.DesignWorkPackages;
import org.junit.jupiter.api.Test;

class DesignWorkPackagesTests {
  private Document document(String body) { return new Document(1,"方案",body,"engineer", Instant.EPOCH); }
  @Test void requiresActualGuidanceAndChecksAndIgnoresExamplesInCodeOrBackground() {
    var result=DesignWorkPackages.read(document("""
        # 巡检平台
        ## 背景与目标
        实施：这是现状描述
        验证：这是背景说明
        ~~~markdown
        ## 工作包：代码块里的示例
        实施：示例步骤
        验证：示例验收
        ~~~
        ## 交付项：…
        实施：待填
        验证：待填
        ## 交付项：消息去重
        ### 实施步骤
        1. 客户端保留事件编号
        2. 写入前核对编号
        ### 完成标准
        连续上报两次后只留一条事件记录
        """),Map.of());
    assertEquals(1,result.items().size());
    var item=result.items().getFirst();
    assertEquals("消息去重",item.title());
    assertTrue(item.guidance().contains("2. 写入前核对编号"));
    assertTrue(item.sourceText().contains("### 完成标准"));
    assertEquals(1,result.issues().size());
  }
  @Test void unrelatedInsertedSectionDoesNotCreateTheSamePackageTwice() {
    String section="## 交付项：交接接口\n实施：按班组读取交接结果\n验收：白班和夜班分别得到各自的交班记录";
    var first=DesignWorkPackages.read(document(section),Map.of()).items().getFirst();
    var next=DesignWorkPackages.read(document("# 新版\n## 范围与约束\n只做一层车间\n" + section),Map.of(first.sourceKey(),"existing"));
    assertEquals(first.sourceText(),next.items().getFirst().sourceText());
    assertEquals("existing",next.items().getFirst().existingTaskId());
  }
  @Test void architectureSimulationDoesNotChangeThePrecedingPackageCriteria() {
    var body = """
        ## 交付项：归档
        实施：按单号存入凭证
        验证：按单号读回凭证

        <!-- mailuo:workflow-simulation -->
        ## 流程仿真
        ### 验证用例
        - 相同单号不重复入库
        <!-- /mailuo:workflow-simulation -->
        """;
    var item = DesignWorkPackages.read(document(body),Map.of()).items().getFirst();
    assertEquals("按单号读回凭证", item.criterion());
    assertTrue(item.sourceText().endsWith("按单号读回凭证"));
  }
  @Test void readsParentOnlyFromARealPackageAndChecksTheFullQuotedSection() {
    String id = "project-work:" + "a".repeat(64);
    String parent = "## 交付项：采集记录\n需求依据\n> 只接收一次\n实施：保留记录编号\n验证：读回同一编号";
    String quoted = parent.lines().map(line -> "> " + line).collect(java.util.stream.Collectors.joining("\n"));
    String section = "## 交付项：写入接口\n父任务编号：" + id + "\n需求依据\n" + quoted + "\n实施：写入记录\n验证：核对相同编号";
    var item = DesignWorkPackages.read(document(section),Map.of()).items().getFirst();
    assertEquals(id,item.parentTaskId());
    assertTrue(DesignWorkPackages.quotesParentSource(item,parent));
    assertFalse(DesignWorkPackages.quotesParentSource(item,parent.substring(0,parent.lastIndexOf('\n'))));
    var legacy = DesignWorkPackages.read(document(section.replace("父任务编号：" + id + "\n","")),Map.of()).items().getFirst();
    assertNull(legacy.parentTaskId());
    assertTrue(DesignWorkPackages.quotesParentSource(legacy,parent));
    var illustrative = DesignWorkPackages.read(document("## 交付项：示例\n~~~\n父任务编号：" + id + "\n需求依据\n" + quoted
        + "\n~~~\n实施：核对原始清单\n验证：读回记录"),Map.of()).items().getFirst();
    assertNull(illustrative.parentTaskId());
    assertFalse(DesignWorkPackages.quotesParentSource(illustrative,parent));
    for (String invalid : new String[]{"父任务编号：未知", "父任务编号：" + id + "\n父任务编号：" + id}) {
      var result = DesignWorkPackages.read(document(section.replace("父任务编号：" + id,invalid)),Map.of());
      assertTrue(result.items().isEmpty());
      assertEquals(1,result.issues().size());
    }
  }
}
