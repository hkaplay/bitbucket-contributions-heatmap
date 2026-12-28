package dev.kaplay.bitbucket.contributions.model;

import net.java.ao.Entity;
import net.java.ao.schema.NotNull;
import net.java.ao.schema.StringLength;
import net.java.ao.schema.Table;
import net.java.ao.schema.Unique;

@Table("CONTRIB_REPO_STATE")
public interface ContribRepoState extends Entity {

    @NotNull
    @Unique
    int getRepositoryId();
    void setRepositoryId(int repositoryId);

    Long getLastIndexedAt();
    void setLastIndexedAt(Long lastIndexedAt);

    boolean isBackfillDone();
    void setBackfillDone(boolean backfillDone);

    @StringLength(450)
    String getLastError();
    void setLastError(String lastError);
}
