package mailuo.workbench.platform.directory.application;

import java.time.Instant;
import java.util.Set;

/** 受信维护命令。调用方负责授权；每次命令只写一个目录记录。 */
public interface DirectoryMaintenance {
    void ensurePerson(String personId, String displayName);
    void ensureOrganization(String organizationId, String displayName, String parentOrganizationId);
    void ensurePosition(String positionId, String displayName, String organizationId);

    void replaceStandingTaskSops(String positionId, Set<String> expected, Set<String> replacement);

    void startAppointment(String personId, String positionId, Instant effectiveFrom);
    void endAppointment(String personId, String positionId, Instant effectiveFrom, Instant effectiveUntil);
}
