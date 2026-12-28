package dev.kaplay.bitbucket.contributions.index;

import com.atlassian.bitbucket.event.CancelableEvent;
import com.atlassian.bitbucket.event.pull.PullRequestDeletedEvent;
import com.atlassian.bitbucket.event.pull.PullRequestEvent;
import com.atlassian.bitbucket.event.repository.RepositoryRefsChangedEvent;
import com.atlassian.bitbucket.permission.Permission;
import com.atlassian.bitbucket.repository.RefChange;
import com.atlassian.bitbucket.repository.Repository;
import com.atlassian.bitbucket.user.SecurityService;
import com.atlassian.event.api.EventListener;
import com.atlassian.event.api.EventPublisher;
import org.springframework.stereotype.Component;
import com.atlassian.plugin.spring.scanner.annotation.export.ExportAsService;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import com.atlassian.sal.api.lifecycle.LifecycleAware;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Inject;

import java.util.List;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Queues push and PR events; the work is done on a single background thread.
 * The queue is not persistent: whatever a restart loses is picked up by the reconciliation at startup.
 */
@Component
@ExportAsService(LifecycleAware.class)
public class IndexEventListener implements LifecycleAware {

    private final EventPublisher eventPublisher;
    private final Indexer indexer;
    private final SecurityService securityService;
    private final ContributionStore store;
    private final Set<PullRequestKey> queuedPullRequests = ConcurrentHashMap.newKeySet();
    private final ExecutorService queue = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("contributions-events").daemon().factory());
    private volatile boolean stopped;

    @Inject
    public IndexEventListener(@ComponentImport EventPublisher eventPublisher,
                              Indexer indexer,
                              @ComponentImport SecurityService securityService,
                              ContributionStore store) {
        this.eventPublisher = eventPublisher;
        this.indexer = indexer;
        this.securityService = securityService;
        this.store = store;
    }

    private record PullRequestKey(int repositoryId, long pullRequestId) {
    }

    /** Active Objects is only ready at this point; the reconciliation at startup catches earlier events. */
    @Override
    public void onStart() {
        eventPublisher.register(this);
    }

    @Override
    public void onStop() {
        eventPublisher.unregister(this);
        stopped = true;
    }

    @PreDestroy
    public void shutdown() {
        onStop();
        queue.shutdownNow();
    }

    @EventListener
    public void onRefsChanged(RepositoryRefsChangedEvent event) {
        List<RefChange> changes = List.copyOf(event.getRefChanges());
        enqueue(event.getRepository(), () -> indexer.indexPush(event.getRepository(), changes, () -> stopped));
    }

    @EventListener
    public void onPullRequest(PullRequestEvent event) {
        if (event instanceof CancelableEvent || event instanceof PullRequestDeletedEvent) {
            return;
        }
        Repository repository = event.getPullRequest().getToRef().getRepository();
        PullRequestKey key = new PullRequestKey(repository.getId(), event.getPullRequest().getId());
        if (queuedPullRequests.add(key)) {
            enqueue(repository, () -> {
                queuedPullRequests.remove(key); // an event arriving during processing can be queued again
                indexer.indexPullRequest(key.repositoryId(), key.pullRequestId(), () -> stopped);
            });
        }
    }

    private void enqueue(Repository repository, Runnable work) {
        queue.execute(() -> {
            if (stopped) {
                return;
            }
            try {
                securityService.withPermission(Permission.SYS_ADMIN, "Contributions index: event").call(() -> {
                    work.run();
                    return null;
                });
            } catch (CancellationException e) {
                // the app is shutting down
            } catch (Exception e) {
                if (stopped) {
                    return; // error while services are withdrawn; the reconciliation at startup completes it
                }
                IndexJobs.recordFailure(store, repository.getId(), e);
            }
        });
    }
}
