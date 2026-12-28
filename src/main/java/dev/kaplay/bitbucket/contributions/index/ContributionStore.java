package dev.kaplay.bitbucket.contributions.index;

import com.atlassian.activeobjects.external.ActiveObjects;
import com.atlassian.bitbucket.user.ApplicationUser;
import com.atlassian.bitbucket.user.UserService;
import org.springframework.stereotype.Component;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import dev.kaplay.bitbucket.contributions.index.ReviewRules.ReviewDay;
import dev.kaplay.bitbucket.contributions.model.ContribCommit;
import dev.kaplay.bitbucket.contributions.model.ContribPullRequest;
import dev.kaplay.bitbucket.contributions.model.ContribRepoState;
import dev.kaplay.bitbucket.contributions.model.ContribReview;
import dev.kaplay.bitbucket.contributions.model.ContribUserAlias;
import dev.kaplay.bitbucket.contributions.util.IdentityResolver;
import jakarta.inject.Inject;
import net.java.ao.Query;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Supplier;

/** All writes to the index tables go through here; every write is idempotent. */
@Component
public class ContributionStore {

    private static final Logger log = LoggerFactory.getLogger(ContributionStore.class);
    private static final int IN_LIMIT = 500;
    private static final int WRITE_ATTEMPTS = 3;

    private final ActiveObjects ao;
    private final UserService userService;

    @Inject
    public ContributionStore(@ComponentImport ActiveObjects ao, @ComponentImport UserService userService) {
        this.ao = ao;
        this.userService = userService;
    }

    public record CommitRow(String id, Integer userId, String email, String name, long timestamp, String message) {
    }

    // --- commits ---

    public void saveCommits(int repositoryId, Collection<CommitRow> rows) {
        if (rows.isEmpty()) {
            return;
        }
        // Writing in order prevents deadlocks when two repositories sharing commits are processed in parallel.
        TreeMap<String, CommitRow> byId = new TreeMap<>();
        rows.forEach(row -> byId.put(row.id(), row));
        for (List<String> ids : chunks(byId.keySet())) {
            write(() -> {
                Set<String> known = new HashSet<>();
                for (ContribCommit existing : findCommits(ids)) {
                    known.add(existing.getCommitId());
                    Integer userId = byId.get(existing.getCommitId()).userId();
                    if (existing.getUserId() == null && userId != null) {
                        existing.setUserId(userId);
                        existing.save();
                    }
                }
                List<Map<String, Object>> fresh = new ArrayList<>();
                for (String id : ids) {
                    if (!known.contains(id)) {
                        fresh.add(columns(repositoryId, byId.get(id)));
                    }
                }
                if (!fresh.isEmpty()) {
                    ao.create(ContribCommit.class, fresh);
                }
                return null;
            });
        }
    }

    public Set<String> knownCommits(Collection<String> commitIds) {
        Set<String> known = new HashSet<>();
        for (List<String> ids : chunks(commitIds)) {
            for (ContribCommit commit : findCommits(ids)) {
                known.add(commit.getCommitId());
            }
        }
        return known;
    }

    /** Applies accounts created and aliases added later to older commits. */
    public void rematchUnknownAuthors() {
        Set<String> emails = new HashSet<>();
        ao.stream(ContribCommit.class,
                Query.select("ID, AUTHOR_EMAIL").where("USER_ID IS NULL AND AUTHOR_EMAIL IS NOT NULL"),
                commit -> emails.add(commit.getAuthorEmail()));
        IdentityResolver identity = newIdentityResolver();
        for (String email : emails) {
            Integer userId = identity.resolveEmail(email);
            if (userId != null) {
                assign(email, "USER_ID IS NULL", userId);
            }
        }
    }

    private void assign(String email, String currentOwner, Integer userId) {
        while (true) {
            ContribCommit[] batch = ao.find(ContribCommit.class,
                    Query.select().where("AUTHOR_EMAIL = ? AND " + currentOwner, email).limit(IN_LIMIT));
            if (batch.length == 0) {
                return;
            }
            write(() -> {
                for (ContribCommit commit : batch) {
                    commit.setUserId(userId);
                    commit.save();
                }
                return null;
            });
        }
    }

    private ContribCommit[] findCommits(List<String> ids) {
        return ao.find(ContribCommit.class, Query.select().where(in("COMMIT_ID", ids.size()), ids.toArray()));
    }

    private static Map<String, Object> columns(int repositoryId, CommitRow row) {
        Map<String, Object> columns = new HashMap<>();
        columns.put("COMMIT_ID", row.id());
        columns.put("REPOSITORY_ID", repositoryId);
        columns.put("USER_ID", row.userId());
        columns.put("AUTHOR_EMAIL", clean(IdentityResolver.normalizeEmail(row.email())));
        columns.put("AUTHOR_NAME", clean(row.name()));
        columns.put("AUTHOR_TIMESTAMP", row.timestamp());
        columns.put("MESSAGE", clean(row.message()));
        return columns;
    }

    // --- pull requests and reviews ---

    public void savePullRequest(int repositoryId, long pullRequestId, int authorId, long createdDate, String state, String title) {
        write(() -> {
            ContribPullRequest[] found = ao.find(ContribPullRequest.class,
                    Query.select().where("REPOSITORY_ID = ? AND PULL_REQUEST_ID = ?", repositoryId, pullRequestId));
            if (found.length > 0) {
                found[0].setState(state);
                found[0].setTitle(clean(title));
                found[0].save();
                return null;
            }
            Map<String, Object> columns = new HashMap<>();
            columns.put("REPOSITORY_ID", repositoryId);
            columns.put("PULL_REQUEST_ID", pullRequestId);
            columns.put("AUTHOR_USER_ID", authorId);
            columns.put("CREATED_DATE", createdDate);
            columns.put("STATE", state);
            columns.put("TITLE", clean(title));
            return ao.create(ContribPullRequest.class, columns);
        });
    }

    void saveReviews(int repositoryId, long pullRequestId, Set<ReviewDay> reviews) {
        if (reviews.isEmpty()) {
            return;
        }
        write(() -> {
            Set<ReviewDay> missing = new HashSet<>(reviews);
            for (ContribReview review : ao.find(ContribReview.class,
                    Query.select().where("REPOSITORY_ID = ? AND PULL_REQUEST_ID = ?", repositoryId, pullRequestId))) {
                missing.remove(new ReviewDay(review.getUserId(), review.getDay()));
            }
            for (ReviewDay review : missing) {
                Map<String, Object> columns = new HashMap<>();
                columns.put("REPOSITORY_ID", repositoryId);
                columns.put("PULL_REQUEST_ID", pullRequestId);
                columns.put("USER_ID", review.userId());
                columns.put("DAY", review.day());
                ao.create(ContribReview.class, columns);
            }
            return null;
        });
    }

    /**
     * Review days are stored as local dates, so a time zone change invalidates them;
     * reindexing writes them again with the correct day.
     */
    public void clearReviews(int repositoryId) {
        write(() -> ao.deleteWithSQL(ContribReview.class, "REPOSITORY_ID = ?", repositoryId));
    }

    // --- repository state ---

    public List<ContribRepoState> repoStates() {
        return Arrays.asList(ao.find(ContribRepoState.class));
    }

    public void markIndexed(int repositoryId) {
        updateState(repositoryId, System.currentTimeMillis(), true, null);
    }

    /** The repository is rescanned in full in the next run. */
    public void markFailed(int repositoryId, String error) {
        updateState(repositoryId, null, false, error);
    }

    public void resetBackfill() {
        write(() -> {
            for (ContribRepoState state : ao.find(ContribRepoState.class, Query.select().where("BACKFILL_DONE = ?", true))) {
                state.setBackfillDone(false);
                state.save();
            }
            return null;
        });
    }

    private void updateState(int repositoryId, Long indexedAt, boolean done, String error) {
        write(() -> {
            ContribRepoState[] found = ao.find(ContribRepoState.class, Query.select().where("REPOSITORY_ID = ?", repositoryId));
            ContribRepoState state = found.length > 0 ? found[0]
                    : ao.create(ContribRepoState.class, Map.of("REPOSITORY_ID", repositoryId));
            if (indexedAt != null) {
                state.setLastIndexedAt(indexedAt);
            }
            state.setBackfillDone(done);
            state.setLastError(error == null ? null : truncate(error, 450));
            state.save();
            return null;
        });
    }

    // --- identities and aliases ---

    public IdentityResolver newIdentityResolver() {
        return new IdentityResolver(this::userIdByEmail);
    }

    private Integer userIdByEmail(String email) {
        ApplicationUser user = userService.findUserByEmail(email);
        if (user != null) {
            return user.getId();
        }
        ContribUserAlias alias = findAlias(email);
        return alias == null ? null : alias.getUserId();
    }

    public List<String> aliases(int userId) {
        return Arrays.stream(ao.find(ContribUserAlias.class, Query.select().where("USER_ID = ?", userId).order("EMAIL")))
                .map(ContribUserAlias::getEmail).toList();
    }

    /** @return false: the email is another user's account email or alias */
    public boolean addAlias(int userId, String rawEmail) {
        String email = IdentityResolver.normalizeEmail(rawEmail);
        ApplicationUser owner = userService.findUserByEmail(email);
        ContribUserAlias existing = findAlias(email);
        if ((owner != null && owner.getId() != userId) || (existing != null && existing.getUserId() != userId)) {
            return false;
        }
        if (existing == null) {
            write(() -> ao.create(ContribUserAlias.class, Map.of("USER_ID", userId, "EMAIL", email)));
        }
        assign(email, "USER_ID IS NULL", userId);
        return true;
    }

    public void removeAlias(int userId, String rawEmail) {
        String email = IdentityResolver.normalizeEmail(rawEmail);
        ContribUserAlias alias = findAlias(email);
        if (alias == null || alias.getUserId() != userId) {
            return;
        }
        write(() -> {
            ao.delete(alias);
            return null;
        });
        Integer owner = userIdByEmail(email);
        if (owner == null) {
            assign(email, "USER_ID IS NOT NULL", null);
        }
    }

    private ContribUserAlias findAlias(String email) {
        ContribUserAlias[] found = ao.find(ContribUserAlias.class, Query.select().where("EMAIL = ?", email));
        return found.length == 0 ? null : found[0];
    }

    // --- helpers ---

    /**
     * If two concurrent writers insert the same row, the unique index rejects one of them;
     * when that operation is retried, it finds the existing row.
     */
    private <T> T write(Supplier<T> work) {
        for (int attempt = 1; ; attempt++) {
            try {
                return ao.executeInTransaction(work::get);
            } catch (RuntimeException e) {
                if (attempt == WRITE_ATTEMPTS) {
                    throw e;
                }
                log.debug("Index write conflict, retrying (attempt {})", attempt);
            }
        }
    }

    static String in(String column, int size) {
        return column + " IN (" + String.join(",", java.util.Collections.nCopies(size, "?")) + ")";
    }

    static <T> List<List<T>> chunks(Collection<T> items) {
        List<T> list = List.copyOf(items);
        List<List<T>> result = new ArrayList<>();
        for (int i = 0; i < list.size(); i += IN_LIMIT) {
            result.add(list.subList(i, Math.min(i + IN_LIMIT, list.size())));
        }
        return result;
    }

    /** PostgreSQL text columns reject the NUL character. */
    static String clean(String value) {
        return value == null ? null : truncate(value.replace("\0", ""), 255);
    }

    private static String truncate(String value, int max) {
        if (value.length() <= max) {
            return value;
        }
        int end = Character.isHighSurrogate(value.charAt(max - 1)) ? max - 1 : max;
        return value.substring(0, end);
    }
}
