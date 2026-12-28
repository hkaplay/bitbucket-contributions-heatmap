package dev.kaplay.bitbucket.contributions.model;

import net.java.ao.Entity;
import net.java.ao.schema.Indexed;
import net.java.ao.schema.NotNull;
import net.java.ao.schema.Table;
import net.java.ao.schema.Unique;

@Table("CONTRIB_USER_ALIAS")
public interface ContribUserAlias extends Entity {

    @NotNull
    @Indexed
    int getUserId();
    void setUserId(int userId);

    /** Lowercase email; an email can belong to only one user. */
    @NotNull
    @Unique
    String getEmail();
    void setEmail(String email);
}
