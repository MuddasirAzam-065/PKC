package pk.pakconnect;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Bean;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;

import java.awt.Desktop;
import java.net.URI;
import java.util.List;

/**
 * Entry point of Pak Constituent Connect.
 *
 * <p>Starts the embedded web server. On startup DataManager loads the Constitution articles
 * from constitution_articles.csv into the ConstitutionMatcher, the demo accounts are created
 * if the database is empty, and the front page (index.html) is opened in the browser.</p>
 */
@SpringBootApplication
public class MainApp {
    private static final Logger LOG = LoggerFactory.getLogger(MainApp.class);

    @Value("${server.port:8080}")
    private int port;

    @Value("${pcc.open-browser:true}")
    private boolean openBrowser;

    /** Password for the admin account when it is first created (set PCC_ADMIN_PASSWORD on a server). */
    @Value("${pcc.admin-password:admin123}")
    private String adminPassword;

    public static void main(String[] args) {
        SpringApplication app = new SpringApplication(MainApp.class);
        app.setHeadless(false); // needed to open the browser
        app.run(args);
    }

    /** The matcher gets the articles that DataManager read from the file. */
    @Bean
    ConstitutionMatcher constitutionMatcher(DataManager dataManager) {
        return new ConstitutionMatcher(dataManager.loadConstitutionArticles());
    }

    /** Demo client and lawyers, created on the first run only, and the admin account. */
    @Bean
    ApplicationRunner demoData(DataManager dataManager, JdbcTemplate jdbc) {
        return args -> {
            allowAdminRole(jdbc);
            dataManager.createDemoAccountsIfEmpty();
            dataManager.createAdminIfMissing(adminPassword);
            dataManager.createDemoCasesIfEmpty();
        };
    }

    /**
     * A database made before the admin panel existed only allows CLIENT and LAWYER in
     * users.role (a check constraint). That old check is removed once, so admins can be saved.
     */
    static void allowAdminRole(JdbcTemplate jdbc) {
        try {
            List<String> old = jdbc.queryForList(
                    "select c.constraint_name from information_schema.check_constraints c "
                            + "join information_schema.table_constraints t on t.constraint_name = c.constraint_name "
                            + "where t.table_name = 'USERS' and c.check_clause like '%ROLE%' "
                            + "and c.check_clause not like '%ADMIN%'", String.class);
            for (String name : old) {
                jdbc.execute("alter table users drop constraint \"" + name + "\"");
                LOG.info("Updated the users table so that admin accounts can be saved");
            }
        } catch (Exception e) {
            LOG.warn("Could not check the users table: {}", e.getMessage());
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    void openFrontPage() {
        String url = "http://localhost:" + port + "/";
        LOG.info("Pak Constituent Connect is running at {}", url);
        if (!openBrowser) {
            return;
        }
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(new URI(url));
            }
        } catch (Exception e) {
            // not a problem: the user can open the address by hand
            LOG.info("Could not open the browser automatically. Open {} yourself.", url);
        }
    }
}
