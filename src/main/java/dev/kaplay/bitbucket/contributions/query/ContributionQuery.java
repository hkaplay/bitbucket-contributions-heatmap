package dev.kaplay.bitbucket.contributions.query;

import com.atlassian.activeobjects.external.ActiveObjects;
import com.atlassian.bitbucket.nav.NavBuilder;
import com.atlassian.bitbucket.permission.PermissionService;
import com.atlassian.bitbucket.repository.Repository;
import com.atlassian.bitbucket.repository.RepositoryService;
import org.springframework.stereotype.Component;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import dev.kaplay.bitbucket.contributions.admin.ContributionSettings;
import dev.kaplay.bitbucket.contributions.model.ContribCommit;
import dev.kaplay.bitbucket.contributions.model.ContribPullRequest;
import dev.kaplay.bitbucket.contributions.model.ContribReview;
import dev.kaplay.bitbucket.contributions.util.DateRange;
import jakarta.inject.Inject;
import net.java.ao.Query;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Reads a user's contributions. A row counts only if the person making the request can read
 * its repository; this also filters out deleted repositories.
 */
@Component
public class ContributionQuery {

    static final int DAY_LIMIT = 100;
    private static final int COMMIT = 0;
    private static final int PULL_REQUEST = 1;
    private static final int REVIEW = 2;

    private final ActiveObjects ao;
    private final NavBuilder navBuilder;
    private final PermissionService permissionService;
    private final RepositoryService repositoryService;
    private final ContributionSettings settings;

    @Inject
    public ContributionQuery(@ComponentImport ActiveObjects ao,
                             @ComponentImport NavBuilder navBuilder,
                             @ComponentImport PermissionService permissionService,
                             @ComponentImport RepositoryService repositoryService,
                             ContributionSettings settings) {
        this.ao = ao;
        this.navBuilder = navBuilder;
        this.permissionService = permissionService;
        this.repositoryService = repositoryService;
        this.settings = settings;
    }

    public record Calendar(Map<String, int[]> days, String timezone, String from, String to) {
    }

    public record RepoTotals(String project, String repo, String name, String url, int commits, int prs, int reviews) {
    }

    public record CommitItem(String id, String message, String project, String repo, String url) {
    }

    public record PullRequestItem(long id, String title, String state, String project, String repo, String url) {
    }

    public record Day(String date, List<CommitItem> commits, List<PullRequestItem> prs, List<PullRequestItem> reviews,
                      boolean truncated) {
    }

    public LocalDate today() {
        return LocalDate.now(settings.get().zone());
    }

    public Calendar calendar(int userId, DateRange range) {
        Map<String, int[]> days = new TreeMap<>();
        ZoneId zone = settings.get().zone();
        visit(userId, range, zone, (type, repositoryId, day) -> days.computeIfAbsent(day, d -> new int[3])[type]++);
        return new Calendar(days, zone.getId(), range.from().toString(), range.to().toString());
    }

    public List<RepoTotals> repositories(int userId, DateRange range) {
        Map<Integer, int[]> totals = new HashMap<>();
        visit(userId, range, settings.get().zone(),
                (type, repositoryId, day) -> totals.computeIfAbsent(repositoryId, id -> new int[3])[type]++);
        List<RepoTotals> result = new ArrayList<>();
        totals.forEach((id, counts) -> {
            Repository repository = repositoryService.getById(id);
            if (repository != null) {
                result.add(new RepoTotals(repository.getProject().getKey(), repository.getSlug(), repository.getName(),
                        navBuilder.repo(repository).buildRelative(), counts[COMMIT], counts[PULL_REQUEST], counts[REVIEW]));
            }
        });
        result.sort(Comparator.comparingInt((RepoTotals r) -> r.commits() + r.prs() + r.reviews()).reversed()
                .thenComparing(RepoTotals::project).thenComparing(RepoTotals::repo));
        return result;
    }

    /** At most {@value #DAY_LIMIT} records in total; the less numerous PRs and reviews take precedence over commits. */
    public Day day(int userId, LocalDate date) {
        ReadableRepositories readable = new ReadableRepositories();
        ZoneId zone = settings.get().zone();
        DateRange range = new DateRange(date, date);
        int remaining = DAY_LIMIT;
        boolean truncated = false;

        List<PullRequestItem> prs = new ArrayList<>();
        for (ContribPullRequest pr : ao.find(ContribPullRequest.class, pullRequests(userId, range, zone).order("CREATED_DATE"))) {
            if (readable.test(pr.getRepositoryId())) {
                if (remaining == 0) {
                    truncated = true;
                    break;
                }
                prs.add(item(pr));
                remaining--;
            }
        }
        List<PullRequestItem> reviews = new ArrayList<>();
        for (ContribReview review : ao.find(ContribReview.class, reviews(userId, range).order("ID"))) {
            if (readable.test(review.getRepositoryId())) {
                if (remaining == 0) {
                    truncated = true;
                    break;
                }
                for (ContribPullRequest pr : ao.find(ContribPullRequest.class, Query.select().where(
                        "REPOSITORY_ID = ? AND PULL_REQUEST_ID = ?", review.getRepositoryId(), review.getPullRequestId()))) {
                    reviews.add(item(pr));
                    remaining--;
                }
            }
        }
        List<CommitItem> commits = new ArrayList<>();
        for (ContribCommit commit : ao.find(ContribCommit.class, commits(userId, range, zone).order("AUTHOR_TIMESTAMP"))) {
            if (readable.test(commit.getRepositoryId())) {
                if (remaining == 0) {
                    truncated = true;
                    break;
                }
                Repository repository = repositoryService.getById(commit.getRepositoryId());
                commits.add(new CommitItem(commit.getCommitId(), commit.getMessage(), repository.getProject().getKey(),
                        repository.getSlug(), navBuilder.repo(repository).commit(commit.getCommitId()).buildRelative()));
                remaining--;
            }
        }
        return new Day(date.toString(), commits, prs, reviews, truncated);
    }

    private PullRequestItem item(ContribPullRequest pr) {
        Repository repository = repositoryService.getById(pr.getRepositoryId());
        return new PullRequestItem(pr.getPullRequestId(), pr.getTitle(), pr.getState(), repository.getProject().getKey(),
                repository.getSlug(), navBuilder.repo(repository).pullRequest(pr.getPullRequestId()).buildRelative());
    }

    private void visit(int userId, DateRange range, ZoneId zone, Visitor visitor) {
        ReadableRepositories readable = new ReadableRepositories();
        ao.stream(ContribCommit.class, commits(userId, range, zone), row -> {
            if (readable.test(row.getRepositoryId())) {
                visitor.visit(COMMIT, row.getRepositoryId(), DateRange.toDay(row.getAuthorTimestamp(), zone).toString());
            }
        });
        ao.stream(ContribPullRequest.class, pullRequests(userId, range, zone), row -> {
            if (readable.test(row.getRepositoryId())) {
                visitor.visit(PULL_REQUEST, row.getRepositoryId(), DateRange.toDay(row.getCreatedDate(), zone).toString());
            }
        });
        ao.stream(ContribReview.class, reviews(userId, range), row -> {
            if (readable.test(row.getRepositoryId())) {
                visitor.visit(REVIEW, row.getRepositoryId(), row.getDay());
            }
        });
    }

    private static Query commits(int userId, DateRange range, ZoneId zone) {
        return Query.select("ID, COMMIT_ID, REPOSITORY_ID, AUTHOR_TIMESTAMP, MESSAGE")
                .where("USER_ID = ? AND AUTHOR_TIMESTAMP >= ? AND AUTHOR_TIMESTAMP < ?",
                        userId, range.startMillis(zone), range.endMillis(zone));
    }

    private static Query pullRequests(int userId, DateRange range, ZoneId zone) {
        return Query.select("ID, REPOSITORY_ID, PULL_REQUEST_ID, CREATED_DATE, STATE, TITLE")
                .where("AUTHOR_USER_ID = ? AND CREATED_DATE >= ? AND CREATED_DATE < ?",
                        userId, range.startMillis(zone), range.endMillis(zone));
    }

    private static Query reviews(int userId, DateRange range) {
        return Query.select("ID, REPOSITORY_ID, PULL_REQUEST_ID, DAY")
                .where("USER_ID = ? AND DAY >= ? AND DAY <= ?", userId, range.from().toString(), range.to().toString());
    }

    @FunctionalInterface
    private interface Visitor {
        void visit(int type, int repositoryId, String day);
    }

    /** One permission check per repository per request. Permission changes take effect on the next request. */
    private final class ReadableRepositories {
        private final Map<Integer, Boolean> known = new HashMap<>();

        boolean test(int repositoryId) {
            return known.computeIfAbsent(repositoryId, permissionService::isRepositoryAccessible);
        }
    }
}
