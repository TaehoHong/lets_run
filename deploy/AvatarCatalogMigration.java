import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;

public class AvatarCatalogMigration {
    public static void main(String[] args) {
        String expected = args[0];
        String target = args[1];
        Flyway flyway = Flyway.configure()
            .dataSource(
                "jdbc:mariadb://" + System.getenv("DB_HOST") + ":3306/running",
                System.getenv("DB_USER"),
                System.getenv("DB_PASSWORD")
            )
            .locations("filesystem:/catalog-release/migration")
            .target(target)
            .load();

        System.out.println("Flyway stage=info");
        String current = version(flyway.info().current());
        MigrationInfo[] pending = flyway.info().pending();
        if (!current.equals(expected) || pending.length != 1 || !version(pending[0]).equals(target)) {
            throw new IllegalStateException("Unexpected migration state");
        }

        System.out.println("Flyway stage=migrate");
        if (flyway.migrate().migrationsExecuted != 1) {
            throw new IllegalStateException("Expected exactly one migration");
        }
        System.out.println("Flyway stage=validate");
        flyway.validate();
        if (!version(flyway.info().current()).equals(target)) {
            throw new IllegalStateException("Expected target version after validation");
        }
    }

    private static String version(MigrationInfo info) {
        return info == null ? "" : info.getVersion().getVersion();
    }
}
