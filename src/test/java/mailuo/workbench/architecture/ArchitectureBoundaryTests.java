package mailuo.workbench.architecture;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** 扫描 import 和完整类名引用，禁止通过改写 import 绕过模块边界。 */
class ArchitectureBoundaryTests {
  private static final Pattern OWNER = Pattern.compile("package\\s+(mailuo\\.workbench\\.(?:business|platform|ai)\\.\\w+)\\.(\\w+)");
  private static final Pattern REFERENCE = Pattern.compile("\\b(mailuo\\.workbench\\.(?:business|platform|ai)\\.\\w+)\\.(\\w+)");

  @Test void modulesUsePublishedContractsAndHaveNoDependencyCycles() throws IOException {
    var graph = new HashMap<String, Set<String>>();
    var errors = new ArrayList<String>();
    try (var paths = Files.walk(Path.of(System.getProperty("mailuo.sourceRoot", "src/main/java")).resolve("mailuo/workbench"))) {
      for (var path : paths.filter(p -> p.toString().endsWith(".java")).toList()) {
        var source = Files.readString(path).replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)^\\s*//.*$", "");
        var owner = OWNER.matcher(source);
        if (!owner.find()) continue;
        var module = owner.group(1);
        var layer = owner.group(2);
        var refs = REFERENCE.matcher(source);
        while (refs.find()) {
          if (!module.equals(refs.group(1))) {
            graph.computeIfAbsent(module, ignored -> new HashSet<>()).add(refs.group(1));
            if (!refs.group(2).equals("api")) errors.add(path + " 跨模块引用实现 " + refs.group());
          } else if (layer.equals("api") && Set.of("application", "adapter", "port", "domain").contains(refs.group(2))) {
            errors.add(path + " 公开契约泄漏内部类型 " + refs.group());
          } else if (layer.equals("domain") && Set.of("application", "adapter", "port").contains(refs.group(2))) {
            errors.add(path + " 领域对象反向依赖 " + refs.group());
          }
        }
        if (Set.of("application", "domain").contains(layer)
            && Pattern.compile("import\\s+(?:org\\.(?:springframework|apache\\.pdfbox|bson)|com\\.mongodb|java\\.(?:net\\.http|nio\\.file|sql))\\.").matcher(source).find())
          errors.add(path + " 核心层直接使用技术框架或外部 IO");
      }
    }
    for (var module : graph.keySet()) detectCycles(module, module, graph, new HashSet<>(), errors);
    assertTrue(errors.isEmpty(), () -> String.join("\n", errors));
  }

  private static void detectCycles(String start, String node, Map<String, Set<String>> graph, Set<String> path, ArrayList<String> errors) {
    if (!path.add(node)) return;
    for (var next : graph.getOrDefault(node, Set.of())) {
      if (next.equals(start)) errors.add("模块依赖环：" + path + " → " + start);
      else detectCycles(start, next, graph, path, errors);
    }
    path.remove(node);
  }
}
