package mailuo.workbench.ai.enterpriseagent.application;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import mailuo.workbench.ai.enterpriseagent.api.AuditObservation;
import mailuo.workbench.ai.enterpriseagent.api.SecurityReviewPlugin;
import mailuo.workbench.ai.enterpriseagent.api.SecurityReviewPlugin.Finding;

/** 独立审计入口。配置变更随重新装配生效，不介入业务提交与授权判定。 */
public final class SecurityReview {
    private final SecurityReviewPlugin selected;

    public SecurityReview(String configuredPluginId, Collection<SecurityReviewPlugin> plugins) {
        Map<String, SecurityReviewPlugin> byId = new HashMap<>();
        for (SecurityReviewPlugin plugin : plugins) {
            String id = plugin.id();
            if (id == null || id.isBlank()) throw new IllegalArgumentException("审核插件缺少标识");
            if (byId.putIfAbsent(id.strip(), plugin) != null) {
                throw new IllegalArgumentException("审核插件标识重复：" + id);
            }
        }
        if (configuredPluginId == null || configuredPluginId.isBlank()) {
            selected = null;
        } else {
            selected = byId.get(configuredPluginId.strip());
            if (selected == null) throw new IllegalArgumentException("找不到配置的审核插件：" + configuredPluginId);
        }
    }

    public boolean enabled() {
        return selected != null;
    }

    public List<Finding> review(AuditObservation observation) {
        Objects.requireNonNull(observation, "缺少待审核观察");
        if (selected == null) return List.of();
        List<Finding> findings = List.copyOf(selected.review(observation));
        for (Finding finding : findings) {
            if (!observation.eventId().equals(finding.eventId())
                    || !finding.basisRefs().stream().allMatch(observation::containsReference)) {
                throw new IllegalStateException("审核发现引用了本次观察以外的事件或依据");
            }
        }
        return findings;
    }
}
