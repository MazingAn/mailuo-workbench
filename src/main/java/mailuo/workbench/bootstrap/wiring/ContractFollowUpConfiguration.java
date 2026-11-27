package mailuo.workbench.bootstrap.wiring;

import com.mongodb.client.MongoDatabase;
import java.time.Clock;
import java.time.ZoneId;
import mailuo.workbench.business.contracts.adapter.out.mongo.MongoContractFollowUps;
import mailuo.workbench.business.contracts.adapter.out.mongo.MongoContractRegister;
import mailuo.workbench.business.contracts.adapter.out.tasks.ContractWorkTasks;
import mailuo.workbench.business.contracts.application.ContractFollowUps;
import mailuo.workbench.business.contracts.application.ContractManagement;
import mailuo.workbench.platform.directory.api.DirectoryQuery;
import mailuo.workbench.platform.task.application.WorkTasks;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class ContractFollowUpConfiguration {
  @Bean ContractFollowUps contractFollowUps(ContractManagement management, MongoDatabase database,
      MongoContractRegister contracts, DirectoryQuery directory, WorkTasks tasks, Clock clock,
      @Value("${mailuo.contracts.follow-up.zone:Asia/Shanghai}") String zone,
      @Value("${mailuo.contracts.follow-up.lead-days:3}") int lead,
      @Value("${mailuo.contracts.follow-up.repeat-days:7}") int repeat,
      @Value("${mailuo.contracts.follow-up.finance-position:${MAILUO_CONTRACT_FINANCE_POSITION:}}") String financePosition) {
    return new ContractFollowUps(management, new MongoContractFollowUps(database, contracts),
        new ContractWorkTasks(management, directory, tasks, clock, financePosition), clock, ZoneId.of(zone), lead, repeat);
  }

  @Bean ScheduledDispatch contractFollowUpDispatch(ContractFollowUps service) { return new ScheduledDispatch(service); }

  static final class ScheduledDispatch {
    private final ContractFollowUps service;
    ScheduledDispatch(ContractFollowUps service) { this.service = service; }

    @Scheduled(cron = "${mailuo.contracts.follow-up.cron:0 */30 * * * *}",
        zone = "${mailuo.contracts.follow-up.zone:Asia/Shanghai}")
    public void run() { service.dispatch(); }
  }
}
