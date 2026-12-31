// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.migrator;

import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.thingsboard.migrator.utils.Storage;

import java.util.List;

@SpringBootApplication
public class MigratorApplication {

    public static void main(String[] args) {
        ConfigurableApplicationContext ctx;
        try {
            ctx = SpringApplication.run(MigratorApplication.class, args);
        } catch (Throwable e) {
            // Logged by Spring Boot. Threads still running, e.g. of the Cassandra driver, would keep the JVM alive
            System.exit(1);
            return;
        }

        boolean exitAfterFinish = ctx.getEnvironment().getProperty("exit_after_finish", Boolean.class, true);
        if (exitAfterFinish) {
            int exitCode = SpringApplication.exit(ctx, () -> 0);
            System.exit(exitCode);
        }
    }

    @Bean
    public ApplicationRunner runner(List<MigrationService> migrationServices, Storage storage) {
        return args -> {
            storage.open();
            for (MigrationService migrationService : migrationServices) {
                migrationService.run();
            }
            storage.close();
        };
    }

}
