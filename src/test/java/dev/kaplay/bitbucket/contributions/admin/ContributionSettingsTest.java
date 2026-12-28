package dev.kaplay.bitbucket.contributions.admin;

import com.atlassian.bitbucket.project.Project;
import com.atlassian.bitbucket.repository.Repository;
import dev.kaplay.bitbucket.contributions.admin.ContributionSettings.Values;
import org.junit.jupiter.api.Test;

import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ContributionSettingsTest {

    @Test
    void excludesWholeProjectsAndSingleRepositories() {
        Values values = new Values("Europe/Istanbul", List.of(" mirror ", "PROJ/old", ""), 2, 500);
        assertTrue(values.excludes(repository("MIRROR", "any")));
        assertTrue(values.excludes(repository("PROJ", "OLD")));
        assertFalse(values.excludes(repository("PROJ", "old-2")));
    }

    @Test
    void rejectsUnusableValues() {
        assertThrows(IllegalArgumentException.class, () -> new Values("Mars/Base", List.of(), 2, 500));
        assertThrows(IllegalArgumentException.class, () -> new Values(null, List.of(), 2, 500));
        assertThrows(IllegalArgumentException.class, () -> new Values("UTC", List.of(), 0, 500));
        assertThrows(IllegalArgumentException.class, () -> new Values("UTC", List.of(), 2, 5));
    }

    @Test
    void blankTimezoneMeansTheServerTimezone() {
        assertEquals(ZoneId.systemDefault(), new Values(" ", List.of(), 2, 500).zone());
        assertEquals(ZoneId.of("Asia/Tokyo"), new Values("Asia/Tokyo", List.of(), 2, 500).zone());
    }

    private static Repository repository(String projectKey, String slug) {
        Project project = mock(Project.class);
        when(project.getKey()).thenReturn(projectKey);
        Repository repository = mock(Repository.class);
        when(repository.getProject()).thenReturn(project);
        when(repository.getSlug()).thenReturn(slug);
        return repository;
    }
}
