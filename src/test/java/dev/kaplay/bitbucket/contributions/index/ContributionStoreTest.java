package dev.kaplay.bitbucket.contributions.index;

import com.atlassian.activeobjects.external.ActiveObjects;
import com.atlassian.bitbucket.user.UserService;
import com.atlassian.sal.api.transaction.TransactionCallback;
import dev.kaplay.bitbucket.contributions.index.ContributionStore.CommitRow;
import dev.kaplay.bitbucket.contributions.model.ContribCommit;
import net.java.ao.Query;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ContributionStoreTest {

    private final ActiveObjects ao = mock(ActiveObjects.class);
    private final ContributionStore store = new ContributionStore(ao, mock(UserService.class));

    @BeforeEach
    void runTransactionsInline() {
        when(ao.executeInTransaction(any())).thenAnswer(call -> ((TransactionCallback<?>) call.getArgument(0)).doInTransaction());
        when(ao.find(eq(ContribCommit.class), any(Query.class))).thenReturn(new ContribCommit[0]);
    }

    private static CommitRow row(String id, Integer userId) {
        return new CommitRow(id, userId, "Dev@Example.com", "Dev", 1L, "message");
    }

    @Test
    void duplicatesInOneBatchAreWrittenOnce() {
        store.saveCommits(5, List.of(row("b", 1), row("a", 1), row("b", 1)));
        List<Map<String, Object>> written = written();
        assertEquals(List.of("a", "b"), written.stream().map(r -> r.get("COMMIT_ID")).toList());
        assertEquals("dev@example.com", written.get(0).get("AUTHOR_EMAIL"));
    }

    @Test
    void knownCommitKeepsItsRepositoryAndOnlyGainsAMissingUser() {
        ContribCommit known = mock(ContribCommit.class);
        when(known.getCommitId()).thenReturn("a");
        when(known.getUserId()).thenReturn(null);
        when(ao.find(eq(ContribCommit.class), any(Query.class))).thenReturn(new ContribCommit[]{known});

        store.saveCommits(9, List.of(row("a", 4)));

        verify(known).setUserId(4);
        verify(known, never()).setRepositoryId(9);
        verify(ao, never()).create(eq(ContribCommit.class), anyList());
    }

    @Test
    void conflictingInsertIsRetriedThenReported() {
        doThrow(new IllegalStateException("unique")).when(ao).create(eq(ContribCommit.class), anyList());
        assertThrows(IllegalStateException.class, () -> store.saveCommits(5, List.of(row("a", 1))));
        verify(ao, times(3)).executeInTransaction(any());
    }

    @Test
    void textIsMadeSafeForTheDatabase() {
        assertEquals("ab", ContributionStore.clean("a\0b"));
        assertEquals(255, ContributionStore.clean("x".repeat(300)).length());
        assertEquals(254, ContributionStore.clean("x".repeat(254) + "😀").length());
        assertEquals("first line", Indexer.firstLine("first line\n\nbody"));
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> written() {
        ArgumentCaptor<List<Map<String, Object>>> rows = ArgumentCaptor.forClass(List.class);
        verify(ao).create(eq(ContribCommit.class), rows.capture());
        return rows.getValue();
    }
}
