package dev.kaplay.bitbucket.contributions.index;

import com.atlassian.bitbucket.pull.PullRequestAction;
import dev.kaplay.bitbucket.contributions.index.ReviewRules.ReviewDay;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Instant;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class ReviewRulesTest {

    private static final int AUTHOR = 1;
    private static final int REVIEWER = 2;

    private static ReviewDay review(int user, PullRequestAction action, String time) {
        return ReviewRules.reviewDay(AUTHOR, user, action, Instant.parse(time).toEpochMilli(), ZoneId.of("Europe/Istanbul"));
    }

    @ParameterizedTest
    @EnumSource(value = PullRequestAction.class, names = {"APPROVED", "REVIEWED", "UNAPPROVED", "COMMENTED"})
    void reviewActionsCount(PullRequestAction action) {
        assertNotNull(review(REVIEWER, action, "2026-03-01T10:00:00Z"));
    }

    @ParameterizedTest
    @EnumSource(value = PullRequestAction.class, names = {"APPROVED", "REVIEWED", "UNAPPROVED", "COMMENTED"}, mode = EnumSource.Mode.EXCLUDE)
    void otherActionsDoNot(PullRequestAction action) {
        assertNull(review(REVIEWER, action, "2026-03-01T10:00:00Z"));
    }

    @Test
    void ownPullRequestIsNotAReview() {
        assertNull(review(AUTHOR, PullRequestAction.COMMENTED, "2026-03-01T10:00:00Z"));
    }

    @Test
    void sameLocalDayCountsOnceAndMidnightSplits() {
        Set<ReviewDay> days = new HashSet<>();
        days.add(review(REVIEWER, PullRequestAction.COMMENTED, "2026-03-01T08:00:00Z"));
        days.add(review(REVIEWER, PullRequestAction.APPROVED, "2026-03-01T20:59:00Z"));
        assertEquals(Set.of(new ReviewDay(REVIEWER, "2026-03-01")), days);
        days.add(review(REVIEWER, PullRequestAction.COMMENTED, "2026-03-01T21:00:00Z"));
        assertEquals(2, days.size());
    }
}
