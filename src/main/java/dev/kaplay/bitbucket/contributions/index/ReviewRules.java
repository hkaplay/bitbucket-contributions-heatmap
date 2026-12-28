package dev.kaplay.bitbucket.contributions.index;

import com.atlassian.bitbucket.pull.PullRequestAction;
import dev.kaplay.bitbucket.contributions.util.DateRange;

import java.time.ZoneId;
import java.util.EnumSet;
import java.util.Set;

/** Decides which PR activities count as a review. */
final class ReviewRules {

    private static final Set<PullRequestAction> REVIEW_ACTIONS = EnumSet.of(
            PullRequestAction.APPROVED,
            PullRequestAction.REVIEWED,      // "Needs work"
            PullRequestAction.UNAPPROVED,
            PullRequestAction.COMMENTED);

    private ReviewRules() {
    }

    /** Null if the activity is not a review; duplicates of (user, day) collapse on their own in a set. */
    static ReviewDay reviewDay(int pullRequestAuthorId, int userId, PullRequestAction action, long timestamp, ZoneId zone) {
        if (userId == pullRequestAuthorId || !REVIEW_ACTIONS.contains(action)) {
            return null;
        }
        return new ReviewDay(userId, DateRange.toDay(timestamp, zone).toString());
    }

    record ReviewDay(int userId, String day) {
    }
}
