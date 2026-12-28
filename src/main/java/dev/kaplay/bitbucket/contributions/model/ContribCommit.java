package dev.kaplay.bitbucket.contributions.model;

import net.java.ao.Entity;
import net.java.ao.schema.Index;
import net.java.ao.schema.Indexed;
import net.java.ao.schema.Indexes;
import net.java.ao.schema.NotNull;
import net.java.ao.schema.StringLength;
import net.java.ao.schema.Table;
import net.java.ao.schema.Unique;

@Table("CONTRIB_COMMIT")
@Indexes(@Index(name = "userTime", methodNames = {"getUserId", "getAuthorTimestamp"}))
public interface ContribCommit extends Entity {

    @NotNull
    @Unique
    @StringLength(40)
    String getCommitId();
    void setCommitId(String commitId);

    /** The repository where the commit was first seen. */
    @NotNull
    @Indexed
    int getRepositoryId();
    void setRepositoryId(int repositoryId);

    /** The matching Bitbucket user; null if there is none. */
    Integer getUserId();
    void setUserId(Integer userId);

    /** Lowercase author email. */
    @Indexed
    String getAuthorEmail();
    void setAuthorEmail(String authorEmail);

    String getAuthorName();
    void setAuthorName(String authorName);

    @NotNull
    @Indexed
    long getAuthorTimestamp();
    void setAuthorTimestamp(long authorTimestamp);

    String getMessage();
    void setMessage(String message);
}
