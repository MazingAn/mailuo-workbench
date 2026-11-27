package mailuo.workbench.platform.directory.domain;

import java.util.ArrayList;
import java.util.List;
import mailuo.workbench.platform.directory.api.DirectoryQuery.Appointment;

/** 同一人同一岗位的任职是半开区间；不同岗位可并行任职。 */
public final class AppointmentSchedule {
    private AppointmentSchedule() {}

    public static List<Appointment> change(List<Appointment> current, Appointment before, Appointment after) {
        var result = new ArrayList<>(current);
        if (before != null && !result.remove(before)) throw new IllegalStateException("任职记录已改变，请刷新");
        if (after != null) {
            if (after.effectiveFrom() == null) throw new IllegalArgumentException("缺少任职开始时间");
            if (after.effectiveUntil() != null && !after.effectiveUntil().isAfter(after.effectiveFrom()))
                throw new IllegalArgumentException("结束时间须晚于开始时间");
            for (var period : result) {
                if (!period.positionId().equals(after.positionId())) continue;
                if ((period.effectiveUntil() == null || after.effectiveFrom().isBefore(period.effectiveUntil()))
                        && (after.effectiveUntil() == null || period.effectiveFrom().isBefore(after.effectiveUntil())))
                    throw new IllegalStateException("同一岗位存在重叠任职");
            }
            result.add(after);
        }
        return List.copyOf(result);
    }
}
