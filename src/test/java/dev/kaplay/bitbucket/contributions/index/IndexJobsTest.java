package dev.kaplay.bitbucket.contributions.index;

import com.atlassian.bitbucket.repository.RepositoryService;
import com.atlassian.bitbucket.user.SecurityService;
import com.atlassian.scheduler.SchedulerService;
import dev.kaplay.bitbucket.contributions.admin.ContributionSettings;
import dev.kaplay.bitbucket.contributions.admin.ContributionSettings.Values;
import org.junit.jupiter.api.Test;

import java.time.ZoneId;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class IndexJobsTest {

    private final ContributionSettings settings = mock(ContributionSettings.class);
    private final ContributionStore store = mock(ContributionStore.class);

    @Test
    void rebuildsWhenTheTimezoneChangedWhileStopped() {
        start("Europe/Istanbul", "UTC");
        verify(store).resetBackfill();
        verify(settings).saveIndexedTimezone(ZoneId.of("Europe/Istanbul"));

        org.mockito.Mockito.reset(store, settings);
        start("Europe/Istanbul", "Europe/Istanbul");
        verify(store, never()).resetBackfill();
        verify(settings, never()).saveIndexedTimezone(any());
    }

    private void start(String current, String indexed) {
        when(settings.get()).thenReturn(new Values(current, List.of(), 2, 500));
        when(settings.indexedTimezone()).thenReturn(indexed);
        new IndexJobs(mock(Indexer.class), mock(RepositoryService.class), mock(SchedulerService.class),
                mock(SecurityService.class, RETURNS_DEEP_STUBS), settings, store).onStart();
    }
}
