package dev.kaplay.bitbucket.contributions.model;

import net.java.ao.Entity;
import net.java.ao.schema.Index;
import net.java.ao.schema.Indexed;
import net.java.ao.schema.Indexes;
import net.java.ao.schema.NotNull;
import net.java.ao.schema.StringLength;
import net.java.ao.schema.Table;

@Table("CONTRIB_REVIEW")
@Indexes(@Index(name = "reviewKey", methodNames = {"getRepositoryId", "getPullRequestId", "getUserId", "getDay"}, unique = true))
public interface ContribReview extends Entity {

    @NotNull
    int getRepositoryId();
    void setRepositoryId(int repositoryId);

    @NotNull
    long getPullRequestId();
    void setPullRequestId(long pullRequestId);

    @NotNull
    @Indexed
    int getUserId();
    void setUserId(int userId);

    /** Local day in the configured time zone, yyyy-MM-dd. */
    @NotNull
    @Indexed
    @StringLength(10)
    String getDay();
    void setDay(String day);
}
