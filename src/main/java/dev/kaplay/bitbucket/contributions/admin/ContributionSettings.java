package dev.kaplay.bitbucket.contributions.admin;

import com.atlassian.bitbucket.repository.Repository;
import org.springframework.stereotype.Component;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import com.atlassian.sal.api.pluginsettings.PluginSettings;
import com.atlassian.sal.api.pluginsettings.PluginSettingsFactory;
import jakarta.inject.Inject;

import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;

@Component
public class ContributionSettings {

    private static final String PREFIX = "dev.kaplay.bitbucket.contributions.";

    private final PluginSettingsFactory factory;

    @Inject
    public ContributionSettings(@ComponentImport PluginSettingsFactory factory) {
        this.factory = factory;
    }

    /**
     * @param timezone the server's time zone if empty
     * @param excluded "PROJECT" or "PROJECT/repo" entries
     */
    public record Values(String timezone, List<String> excluded, int parallelism, int batchSize) {

        public Values {
            if (timezone == null) {
                throw new IllegalArgumentException("timezone is required");
            }
            timezone = timezone.trim();
            try {
                zone(timezone);
            } catch (DateTimeException e) {
                throw new IllegalArgumentException("invalid timezone");
            }
            excluded = excluded == null ? List.of()
                    : excluded.stream().map(String::trim).filter(s -> !s.isEmpty()).distinct().toList();
            if (parallelism < 1 || parallelism > 8) {
                throw new IllegalArgumentException("parallelism must be 1-8");
            }
            if (batchSize < 50 || batchSize > 1000) {
                throw new IllegalArgumentException("batchSize must be 50-1000");
            }
        }

        public ZoneId zone() {
            return zone(timezone);
        }

        private static ZoneId zone(String timezone) {
            return timezone.isEmpty() ? ZoneId.systemDefault() : ZoneId.of(timezone);
        }

        public boolean excludes(Repository repository) {
            String project = repository.getProject().getKey().toLowerCase(Locale.ROOT);
            String full = project + "/" + repository.getSlug().toLowerCase(Locale.ROOT);
            return excluded.stream().map(s -> s.toLowerCase(Locale.ROOT)).anyMatch(s -> s.equals(project) || s.equals(full));
        }
    }

    public Values get() {
        PluginSettings settings = factory.createGlobalSettings();
        return new Values(
                read(settings, "timezone", ""),
                List.of(read(settings, "excluded", "").split("\n")),
                Integer.parseInt(read(settings, "parallelism", "2")),
                Integer.parseInt(read(settings, "batchSize", "500")));
    }

    public void save(Values values) {
        PluginSettings settings = factory.createGlobalSettings();
        settings.put(PREFIX + "timezone", values.timezone());
        settings.put(PREFIX + "excluded", String.join("\n", values.excluded()));
        settings.put(PREFIX + "parallelism", String.valueOf(values.parallelism()));
        settings.put(PREFIX + "batchSize", String.valueOf(values.batchSize()));
    }

    /** Time zone in which the indexed review days were calculated; empty if nothing has been indexed yet. */
    public String indexedTimezone() {
        return read(factory.createGlobalSettings(), "indexedTimezone", "");
    }

    public void saveIndexedTimezone(ZoneId zone) {
        factory.createGlobalSettings().put(PREFIX + "indexedTimezone", zone.getId());
    }

    private static String read(PluginSettings settings, String key, String fallback) {
        Object value = settings.get(PREFIX + key);
        return value instanceof String s && !s.isEmpty() ? s : fallback;
    }
}
