package mailuo.workbench.bootstrap.ops;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import mailuo.workbench.bootstrap.WorkbenchApplication;
import mailuo.workbench.platform.directory.adapter.out.mongo.MongoDirectory;

import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;

/** 仅供掌握工作站数据库凭据的运维人员在控制台建档和管理账号。 */
public final class WorkstationAdministration {
    private WorkstationAdministration() {}

    public static void run(String[] args) throws IOException {
        try (var context = new SpringApplicationBuilder(WorkbenchApplication.class)
                .web(WebApplicationType.NONE).run()) {
            context.getBean(MongoDirectory.class).initializeIndexes();
            var operations = context.getBean(DirectoryAdminOperations.class);
            if (args[0].equals("account")) {
                changeAccount(args, operations);
            } else {
                changeDirectory(args, operations);
            }
            System.out.println("工作站操作完成。");
        }
    }

    private static void changeAccount(String[] args, DirectoryAdminOperations operations)
            throws IOException {
        boolean fromPipe = args.length == 6 && args[5].equals("--password-stdin");
        boolean create = (args.length == 5 || fromPipe) && args[1].equals("create");
        boolean changeStatus = args.length == 3 && (args[1].equals("disable") || args[1].equals("enable"));
        if (!create && !changeStatus) {
            throw new IllegalArgumentException(
                    "account create <personId> <loginName> <displayName> [--password-stdin]"
                    + " | account disable <personId> | account enable <personId>");
        }
        if (create) {
            char[] password = readPassword(fromPipe);
            try {
                operations.createAccount(args[2], args[3], args[4], password);
            } finally {
                Arrays.fill(password, '\0');
            }
        } else {
            operations.setEnabled(args[2], args[1].equals("enable"));
        }
    }

    private static void changeDirectory(String[] args, DirectoryAdminOperations directory) {
        switch (args.length > 1 ? args[1] : "") {
            case "organization" -> {
                if (args.length != 4 && args.length != 5) throw usage("organization <id> <name> [parentId]");
                directory.createOrganization(args[2], args[3], args.length == 5 ? args[4] : null);
            }
            case "position" -> {
                if (args.length != 5) throw usage("position <id> <name> <organizationId>");
                directory.createPosition(args[2], args[3], args[4]);
            }
            case "bind-sop", "unbind-sop" -> {
                if (args.length != 4) throw usage(args[1] + " <positionId> <sopId>");
                directory.changeSop(args[2], args[3], args[1].equals("bind-sop"));
            }
            case "appoint" -> {
                if (args.length != 5) throw usage("appoint <personId> <positionId> <from>");
                directory.appoint(args[2], args[3], Instant.parse(args[4]));
            }
            case "end-appointment" -> {
                if (args.length != 6) throw usage("end-appointment <personId> <positionId> <from> <until>");
                directory.end(args[2], args[3], Instant.parse(args[4]), Instant.parse(args[5]));
            }
            default -> throw usage("organization | position | bind-sop | unbind-sop | appoint | end-appointment");
        }
    }

    private static IllegalArgumentException usage(String arguments) {
        return new IllegalArgumentException("directory " + arguments);
    }

    private static char[] readPassword(boolean fromPipe) throws IOException {
        if (fromPipe) {
            var reader = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
            String line = reader.readLine();
            if (line != null) return line.toCharArray();
        } else if (System.console() != null) {
            char[] password = System.console().readPassword("工作站密码（12 至 256 个字符）：");
            if (password != null) return password;
        }
        throw new IllegalArgumentException("请在交互终端输入密码，或使用 --password-stdin 从标准输入读取。");
    }
}
