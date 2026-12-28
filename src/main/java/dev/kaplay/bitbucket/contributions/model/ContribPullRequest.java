package dev.kaplay.bitbucket.contributions.model;

import net.java.ao.Entity;
import net.java.ao.schema.Index;
import net.java.ao.schema.Indexed;
import net.java.ao.schema.Indexes;
import net.java.ao.schema.NotNull;
import net.java.ao.schema.StringLength;
import net.java.ao.schema.Table;

@Table("CONTRIB_PULL_REQUEST")
@Indexes(@Index(name = "repoPr", methodNames = {"getRepositoryId", "getPullRequestId"}, unique = true))
public interface ContribPullRequest extends Entity {

    @NotNull
    int getRepositoryId();
    void setRepositoryId(int repositoryId);

    @NotNull
    long getPullRequestId();
    void setPullRequestId(long pullRequestId);

    @NotNull
    @Indexed
    int getAuthorUserId();
    void setAuthorUserId(int authorUserId);

    @NotNull
    @Indexed
    long getCreatedDate();
    void setCreatedDate(long createdDate);

    @StringLength(20)
    String getState();
    void setState(String state);

    String getTitle();
    void setTitle(String title);
}
