package dev.kaplay.bitbucket.contributions.index;

import com.atlassian.bitbucket.commit.BulkCommitsRequest;
import com.atlassian.bitbucket.commit.Commit;
import com.atlassian.bitbucket.commit.CommitService;
import com.atlassian.bitbucket.commit.CommitsBetweenRequest;
import com.atlassian.bitbucket.pull.PullRequest;
import com.atlassian.bitbucket.pull.PullRequestCommitsRequest;
import com.atlassian.bitbucket.pull.PullRequestOrder;
import com.atlassian.bitbucket.pull.PullRequestSearchRequest;
import com.atlassian.bitbucket.pull.PullRequestService;
import com.atlassian.bitbucket.pull.PullRequestState;
import com.atlassian.bitbucket.repository.Branch;
import com.atlassian.bitbucket.repository.MinimalRef;
import com.atlassian.bitbucket.repository.NoDefaultBranchException;
import com.atlassian.bitbucket.repository.RefChange;
import com.atlassian.bitbucket.repository.RefChangeType;
import com.atlassian.bitbucket.repository.RefOrder;
import com.atlassian.bitbucket.repository.RefService;
import com.atlassian.bitbucket.repository.Repository;
import com.atlassian.bitbucket.repository.RepositoryBranchesRequest;
import com.atlassian.bitbucket.repository.RepositoryService;
import com.atlassian.bitbucket.repository.StandardRefType;
import com.atlassian.bitbucket.util.Page;
import com.atlassian.bitbucket.util.PageProvider;
import com.atlassian.bitbucket.util.PageRequest;
import com.atlassian.bitbucket.util.PageUtils;
import org.springframework.stereotype.Component;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import dev.kaplay.bitbucket.contributions.admin.ContributionSettings;
import dev.kaplay.bitbucket.contributions.index.ContributionStore.CommitRow;
import dev.kaplay.bitbucket.contributions.index.ReviewRules.ReviewDay;
import dev.kaplay.bitbucket.contributions.util.IdentityResolver;
import jakarta.inject.Inject;

import java.time.Duration;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/** Reads from Bitbucket services and writes to {@link ContributionStore}. The caller must provide read permission. */
@Component
public class Indexer {

    static final Duration HISTORY = Duration.ofDays(400);
    private static final Duration RECONCILE_PULL_REQUESTS = Duration.ofDays(2);
    /** This many consecutive old commits must be seen, so that commits with a skewed clock do not stop the walk early. */
    private static final int OLD_COMMITS_BEFORE_STOP = 200;
    private static final int BRANCH_CHUNK = 50;
    private static final int PAGE = 100;
    private static final long PAUSE_MILLIS = 50;

    private final CommitService commitService;
    private final PullRequestService pullRequestService;
    private final RefService refService;
    private final RepositoryService repositoryService;
    private final ContributionSettings settings;
    private final ContributionStore store;

    @Inject
    public Indexer(@ComponentImport CommitService commitService,
                   @ComponentImport PullRequestService pullRequestService,
                   @ComponentImport RefService refService,
                   @ComponentImport RepositoryService repositoryService,
                   ContributionSettings settings,
                   ContributionStore store) {
        this.commitService = commitService;
        this.pullRequestService = pullRequestService;
        this.refService = refService;
        this.repositoryService = repositoryService;
        this.settings = settings;
        this.store = store;
    }

    /**
     * @param full true: rescans the 400-day history. false: only completes branches whose tip is
     *             not in the index and PRs updated in the last two days.
     */
    void indexRepository(Repository repository, boolean full, BooleanSupplier stop) {
        Run run = new Run(stop);
        indexBranches(repository, full, run);
        long prsSince = System.currentTimeMillis() - (full ? HISTORY : RECONCILE_PULL_REQUESTS).toMillis();
        PullRequestSearchRequest search = new PullRequestSearchRequest.Builder()
                .toRepositoryId(repository.getId())
                .updatedSince(new Date(prsSince))
                .order(PullRequestOrder.NEWEST)
                .withProperties(false)
                .build();
        forEachPage(PAGE, page -> pullRequestService.search(search, page), page -> {
            for (PullRequest pullRequest : page.getValues()) {
                indexPullRequest(pullRequest, run);
            }
            return true;
        }, run);
    }

    void indexPush(Repository repository, Collection<RefChange> changes, BooleanSupplier stop) {
        if (settings.get().excludes(repository)) {
            return;
        }
        Set<String> include = new HashSet<>();
        Set<String> exclude = new HashSet<>();
        MinimalRef defaultBranch = repositoryService.getDefaultBranch(repository);
        boolean defaultChanged = false;
        for (RefChange change : changes) {
            if (change.getRef().getType() != StandardRefType.BRANCH || change.getType() == RefChangeType.DELETE) {
                continue;
            }
            include.add(change.getToHash());
            if (change.getType() == RefChangeType.UPDATE) {
                exclude.add(change.getFromHash());
            }
            defaultChanged |= defaultBranch != null && defaultBranch.getId().equals(change.getRef().getId());
        }
        if (include.isEmpty()) {
            return;
        }
        if (defaultBranch != null && !defaultChanged) {
            exclude.add(defaultBranch.getId());
        }
        walk(repository, include, exclude, new Run(stop));
    }

    void indexPullRequest(int repositoryId, long pullRequestId, BooleanSupplier stop) {
        PullRequest pullRequest = pullRequestService.getById(repositoryId, pullRequestId);
        if (pullRequest != null && !settings.get().excludes(pullRequest.getToRef().getRepository())) {
            indexPullRequest(pullRequest, new Run(stop));
        }
    }

    private void indexBranches(Repository repository, boolean full, Run run) {
        if (repositoryService.isEmpty(repository)) {
            return;
        }
        Branch defaultBranch = defaultBranch(repository);
        Set<String> tips = new HashSet<>();
        if (defaultBranch != null) {
            tips.add(defaultBranch.getLatestCommit());
        }
        RepositoryBranchesRequest request = new RepositoryBranchesRequest.Builder(repository)
                .order(RefOrder.MODIFICATION).build();
        // Branches come newest first; stop at the first tip older than the threshold.
        forEachPage(PAGE, page -> refService.getBranches(request, page), page -> {
            List<String> ids = page.stream().map(Branch::getLatestCommit).distinct().toList();
            Map<String, Date> dates = commitDates(repository, ids);
            for (String id : ids) {
                Date date = dates.get(id);
                if (date != null && date.getTime() < run.threshold) {
                    return false;
                }
                tips.add(id);
            }
            return true;
        }, run);

        if (!full) {
            tips.removeAll(store.knownCommits(tips));
        }
        Set<String> exclude = Set.of();
        if (defaultBranch != null) {
            if (tips.remove(defaultBranch.getLatestCommit())) {
                walk(repository, Set.of(defaultBranch.getLatestCommit()), Set.of(), run);
            }
            exclude = Set.of(defaultBranch.getLatestCommit());
        }
        List<String> others = List.copyOf(tips);
        for (int i = 0; i < others.size(); i += BRANCH_CHUNK) {
            walk(repository, others.subList(i, Math.min(i + BRANCH_CHUNK, others.size())), exclude, run);
        }
    }

    private Branch defaultBranch(Repository repository) {
        try {
            return refService.getDefaultBranch(repository);
        } catch (NoDefaultBranchException e) {
            return null; // the default branch has not been created yet or was deleted
        }
    }

    private Map<String, Date> commitDates(Repository repository, List<String> ids) {
        Map<String, Date> dates = new HashMap<>();
        if (!ids.isEmpty()) {
            commitService.streamCommits(new BulkCommitsRequest.Builder()
                    .commits(repository, ids).ignoreMissing(true).maxMessageLength(0).build(), (commit, repositories) -> {
                dates.put(commit.getId(), commit.getCommitterTimestamp());
                return true;
            });
        }
        return dates;
    }

    private void walk(Repository repository, Collection<String> include, Collection<String> exclude, Run run) {
        CommitsBetweenRequest request = new CommitsBetweenRequest.Builder(repository)
                .include(include).exclude(exclude).ignoreMissing(true).maxMessageLength(1024).build();
        int[] consecutiveOld = {0};
        forEachPage(run.batchSize, page -> commitService.getCommitsBetween(request, page), page -> {
            for (Commit commit : page.getValues()) {
                boolean old = commit.getCommitterTimestamp().getTime() < run.threshold;
                consecutiveOld[0] = old ? consecutiveOld[0] + 1 : 0;
            }
            saveCommits(repository, page, run);
            return consecutiveOld[0] < OLD_COMMITS_BEFORE_STOP;
        }, run);
    }

    private void saveCommits(Repository repository, Page<Commit> page, Run run) {
        List<CommitRow> rows = new ArrayList<>();
        for (Commit commit : page.getValues()) {
            long timestamp = commit.getAuthorTimestamp().getTime();
            if (timestamp >= run.threshold) {
                rows.add(new CommitRow(commit.getId(), run.identity.resolve(commit.getAuthor()),
                        commit.getAuthor().getEmailAddress(), commit.getAuthor().getName(), timestamp,
                        firstLine(commit.getMessage())));
            }
        }
        store.saveCommits(repository.getId(), rows);
    }

    private void indexPullRequest(PullRequest pullRequest, Run run) {
        Repository repository = pullRequest.getToRef().getRepository();
        int authorId = pullRequest.getAuthor().getUser().getId();
        store.savePullRequest(repository.getId(), pullRequest.getId(), authorId, pullRequest.getCreatedDate().getTime(),
                pullRequest.getState().name(), pullRequest.getTitle());

        if (pullRequest.getState() == PullRequestState.MERGED) {
            PullRequestCommitsRequest commits = new PullRequestCommitsRequest.Builder(pullRequest).maxMessageLength(1024).build();
            forEachPage(run.batchSize, page -> pullRequestService.getCommits(commits, page), page -> {
                saveCommits(repository, page, run);
                return true;
            }, run);
        }

        Set<ReviewDay> reviews = new HashSet<>();
        forEachPage(PAGE, page -> pullRequestService.getActivities(repository.getId(), pullRequest.getId(), page), page -> {
            page.stream()
                    .map(a -> ReviewRules.reviewDay(authorId, a.getUser().getId(), a.getAction(), a.getCreatedDate().getTime(), run.zone))
                    .filter(java.util.Objects::nonNull)
                    .forEach(reviews::add);
            return true;
        }, run);
        store.saveReviews(repository.getId(), pullRequest.getId(), reviews);
    }

    /** @param handler returns true to continue with the next page */
    private static <T> void forEachPage(int limit, PageProvider<T> provider, Predicate<Page<T>> handler, Run run) {
        PageRequest request = PageUtils.newRequest(0, limit);
        while (request != null) {
            run.checkStopped();
            Page<T> page = provider.get(request);
            if (!handler.test(page) || page.getIsLastPage()) {
                return;
            }
            request = page.getNextPageRequest();
            run.pause();
        }
    }

    static String firstLine(String message) {
        return message == null ? null : message.lines().findFirst().orElse("");
    }

    /** Constants of a single indexing run. */
    private final class Run {
        final long threshold = System.currentTimeMillis() - HISTORY.toMillis();
        final IdentityResolver identity = store.newIdentityResolver();
        final ZoneId zone;
        final int batchSize;
        final BooleanSupplier stop;

        Run(BooleanSupplier stop) {
            ContributionSettings.Values values = settings.get();
            this.zone = values.zone();
            this.batchSize = values.batchSize();
            this.stop = stop;
        }

        void checkStopped() {
            if (stop.getAsBoolean()) {
                throw new CancellationException();
            }
        }

        void pause() {
            try {
                Thread.sleep(PAUSE_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new CancellationException();
            }
        }
    }
}
