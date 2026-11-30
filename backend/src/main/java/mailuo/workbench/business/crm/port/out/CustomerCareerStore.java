package mailuo.workbench.business.crm.port.out;

import java.util.List;
import mailuo.workbench.business.crm.api.CustomerCareer.Appointment;

public interface CustomerCareerStore {
  List<Appointment> appointments(String personId, int offset, int limit);
  Appointment saveAppointment(String personId, Appointment appointment);
}
