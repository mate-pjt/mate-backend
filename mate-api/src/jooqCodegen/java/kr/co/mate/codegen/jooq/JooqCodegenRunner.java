package kr.co.mate.codegen.jooq;

import org.flywaydb.core.Flyway;
import org.jooq.codegen.GenerationTool;
import org.jooq.meta.jaxb.Configuration;
import org.jooq.meta.jaxb.Database;
import org.jooq.meta.jaxb.Generate;
import org.jooq.meta.jaxb.Generator;
import org.jooq.meta.jaxb.Jdbc;
import org.jooq.meta.jaxb.Target;
import org.testcontainers.postgresql.PostgreSQLContainer;

public final class JooqCodegenRunner {
    private JooqCodegenRunner() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            throw new IllegalArgumentException("사용법: JooqCodegenRunner <generatedDir> <migrationDir>");
        }

        String generatedDir = args[0];
        String migrationDir = args[1];

        try (PostgreSQLContainer postgres =
                 new PostgreSQLContainer("postgres:16")
                     .withDatabaseName("mate_app")
                     .withUsername("mate")
                     .withPassword("mate1234")) {
            postgres.start();

            migrate(postgres, migrationDir);
            generate(postgres, generatedDir);
        }
    }

    private static void migrate(PostgreSQLContainer postgres, String migrationDir) {
        Flyway.configure()
            .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
            .locations("filesystem:" + migrationDir)
            .load()
            .migrate();
    }

    private static void generate(PostgreSQLContainer postgres, String generatedDir) throws Exception {
        Configuration configuration =
            new Configuration()
                .withJdbc(
                    new Jdbc()
                        .withDriver(postgres.getDriverClassName())
                        .withUrl(postgres.getJdbcUrl())
                        .withUser(postgres.getUsername())
                        .withPassword(postgres.getPassword())
                )
                .withGenerator(
                    new Generator()
                        .withName("org.jooq.codegen.KotlinGenerator")
                        .withDatabase(
                            new Database()
                                .withName("org.jooq.meta.postgres.PostgresDatabase")
                                .withInputSchema("public")
                                .withIncludes(".*")
                                .withExcludes("flyway_schema_history")
                        )
                        .withGenerate(
                            new Generate()
                                .withDeprecated(false)
                                .withRoutines(false)
                                .withRecords(true)
                                .withPojos(false)
                        )
                        .withTarget(
                            new Target()
                                .withPackageName("kr.co.mate.mate_api.generated.jooq")
                                .withDirectory(generatedDir)
                        )
                );

        GenerationTool.generate(configuration);
    }
}
