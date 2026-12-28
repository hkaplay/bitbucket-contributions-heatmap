package dev.kaplay.bitbucket.contributions.index;

import com.atlassian.bitbucket.permission.Permission;
import com.atlassian.bitbucket.repository.Repository;
import com.atlassian.bitbucket.repository.RepositoryService;
import com.atlassian.bitbucket.user.SecurityService;
import com.atlassian.bitbucket.util.PageUtils;
import org.springframework.stereotype.Component;
import com.atlassian.plugin.spring.scanner.annotation.export.ExportAsService;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import com.atlassian.sal.api.lifecycle.LifecycleAware;
import com.atlassian.scheduler.JobRunnerResponse;
import com.atlassian.scheduler.SchedulerService;
import com.atlassian.scheduler.SchedulerServiceException;
import com.atlassian.scheduler.config.JobConfig;
import com.atlassian.scheduler.config.JobId;
import com.atlassian.scheduler.config.JobRunnerKey;
import com.atlassian.scheduler.config.RunMode;
import com.atlassian.scheduler.config.Schedule;
import dev.kaplay.bitbucket.contributions.admin.ContributionSettings;
import dev.kaplay.bitbucket.contributions.model.ContribRepoState;
import jakarta.inject.Inject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

/**
 * Backfill and reconciliation are the same run: unfinished repositories are scanned in full, finished ones incrementally.
 * It runs at startup (for anything missed while stopped), every night, and when an administrator asks for it.
 */
@Component
@ExportAsService(LifecycleAware.class)
public class IndexJobs implements LifecycleAware {

    private static final Logger log = LoggerFactory.getLogger(IndexJobs.class);
    private static final JobRunnerKey NOW_RUNNER = JobRunnerKey.of("dev.kaplay.bitbucket.contributions.now");
    private static final JobRunnerKey NIGHTLY_RUNNER = JobRunnerKey.of("dev.kaplay.bitbucket.contributions.nightly");
    private static final JobId NOW_JOB = JobId.of(NOW_RUNNER.toString());
    private static final JobId NIGHTLY_JOB = JobId.of(NIGHTLY_RUNNER.toString());
    private static final String NIGHTLY_CRON = "0 0 3 * * ?";

    private final Indexer indexer;
    private final RepositoryService repositoryService;
    private final SchedulerService schedulerService;
    private final SecurityService securityService;
    private final ContributionSettings settings;
    private final ContributionStore store;
    private final AtomicBoolean running = new AtomicBoolean();
    private volatile boolean stopped;

    @Inject
    public IndexJobs(Indexer indexer,
                     @ComponentImport RepositoryService repositoryService,
                     @ComponentImport SchedulerService schedulerService,
                     @ComponentImport SecurityService securityService,
                     ContributionSettings settings,
                     ContributionStore store) {
        this.indexer = indexer;
        this.repositoryService = repositoryService;
        this.schedulerService = schedulerService;
        this.securityService = securityService;
        this.settings = settings;
        this.store = store;
    }

    @Override
    public void onStart() {
        stopped = false;
        schedulerService.registerJobRunner(NOW_RUNNER, request -> run());
        schedulerService.registerJobRunner(NIGHTLY_RUNNER, request -> run());
        // Even if the setting is unchanged, the server's time zone may have changed while stopped.
        if (settings.get().zone().getId().equals(settings.indexedTimezone())) {
            scheduleNightly();
            scheduleNow();
        } else {
            timezoneChanged();
        }
    }

    @Override
    public void onStop() {
        stopped = true;
        schedulerService.unregisterJobRunner(NOW_RUNNER);
        schedulerService.unregisterJobRunner(NIGHTLY_RUNNER);
    }

    public boolean isRunning() {
        return running.get();
    }

    /** @return false: a run is already in progress */
    public boolean reindex() {
        if (running.get()) {
            return false;
        }
        store.resetBackfill();
        scheduleNow();
        return true;
    }

    /** After a time zone change: recalculates review days in the new zone and moves the nightly job to the new local time. */
    public void timezoneChanged() {
        scheduleNightly();
        for (Repository repository : repositories()) {
            store.clearReviews(repository.getId());
        }
        reindex();
        settings.saveIndexedTimezone(settings.get().zone());
    }

    /** Repositories to index; forks come last so that shared commits are attributed to the source repository. */
    public List<Repository> repositories() {
        ContributionSettings.Values values = settings.get();
        List<Repository> sources = new ArrayList<>();
        List<Repository> forks = new ArrayList<>();
        securityService.withPermission(Permission.SYS_ADMIN, "Contributions index: list repositories").call(() -> {
            PageUtils.toStream(repositoryService::findAll, 500)
                    .filter(repository -> !values.excludes(repository))
                    .forEach(repository -> (repository.isFork() ? forks : sources).add(repository));
            return null;
        });
        sources.addAll(forks);
        return sources;
    }

    private void scheduleNow() {
        schedule(NOW_JOB, NOW_RUNNER, Schedule.runOnce(null));
    }

    private void scheduleNightly() {
        schedule(NIGHTLY_JOB, NIGHTLY_RUNNER,
                Schedule.forCronExpression(NIGHTLY_CRON, TimeZone.getTimeZone(settings.get().zone())));
    }

    private void schedule(JobId id, JobRunnerKey runner, Schedule schedule) {
        try {
            schedulerService.scheduleJob(id, JobConfig.forJobRunnerKey(runner)
                    .withRunMode(RunMode.RUN_ONCE_PER_CLUSTER).withSchedule(schedule));
        } catch (SchedulerServiceException e) {
            throw new IllegalStateException("Could not schedule " + id, e);
        }
    }

    private JobRunnerResponse run() {
        if (!running.compareAndSet(false, true)) {
            return JobRunnerResponse.aborted("Already running");
        }
        try {
            Set<Integer> completed = store.repoStates().stream()
                    .filter(ContribRepoState::isBackfillDone)
                    .map(ContribRepoState::getRepositoryId).collect(Collectors.toSet());
            List<Repository> repositories = repositories();
            log.info("Indexing contributions of {} repositories", repositories.size());
            // Forks start only after all source repositories have finished.
            for (boolean forks : new boolean[]{false, true}) {
                indexAll(repositories.stream().filter(r -> r.isFork() == forks).toList(), completed);
            }
            if (stopped) {
                return JobRunnerResponse.aborted("Plugin stopped");
            }
            store.rematchUnknownAuthors();
            log.info("Contribution indexing finished");
            return JobRunnerResponse.success();
        } finally {
            running.set(false);
        }
    }

    private void indexAll(List<Repository> repositories, Set<Integer> completed) {
        ExecutorService pool = Executors.newFixedThreadPool(settings.get().parallelism(),
                Thread.ofPlatform().name("contributions-index-", 0).daemon().factory());
        try {
            List<Future<?>> tasks = new ArrayList<>();
            for (Repository repository : repositories) {
                tasks.add(pool.submit(() -> indexOne(repository, !completed.contains(repository.getId()))));
            }
            for (Future<?> task : tasks) {
                task.get();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (java.util.concurrent.ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        } finally {
            pool.shutdownNow();
        }
    }

    private void indexOne(Repository repository, boolean full) {
        if (stopped) {
            return;
        }
        try {
            securityService.withPermission(Permission.SYS_ADMIN, "Contributions index").call(() -> {
                indexer.indexRepository(repository, full, () -> stopped);
                return null;
            });
            store.markIndexed(repository.getId());
        } catch (CancellationException e) {
            log.debug("Indexing of repository {} was interrupted; it will resume later", repository.getId());
        } catch (Exception e) {
            recordFailure(store, repository.getId(), e);
        }
    }

    static void recordFailure(ContributionStore store, int repositoryId, Exception e) {
        log.warn("Could not index contributions of repository {}", repositoryId, e);
        try {
            store.markFailed(repositoryId, e.getClass().getSimpleName() + ": " + e.getMessage());
        } catch (RuntimeException inner) {
            log.warn("Could not store the indexing error of repository {}", repositoryId, inner);
        }
    }
}
