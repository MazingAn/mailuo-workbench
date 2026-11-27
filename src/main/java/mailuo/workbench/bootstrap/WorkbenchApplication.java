package mailuo.workbench.bootstrap;

import java.io.IOException;
import mailuo.workbench.bootstrap.ops.WorkstationAdministration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class WorkbenchApplication {

    public static void main(String[] args) throws IOException {
        if (args.length > 0 && (args[0].equals("account") || args[0].equals("directory"))) {
            WorkstationAdministration.run(args);
        } else {
            SpringApplication.run(WorkbenchApplication.class, args);
        }
    }
}
