package org.example.ultitools.external.report;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;

@Table("player_reports")
public class Report extends BaseDataEntity<String> {
    @Column("player") private String player;
    @Column("reason") private String reason;
    @Column(value = "created", type = "BIGINT") private long created;

    public Report() {
        // UltiTools uses this constructor when reading rows.
    }

    public Report(String player, String reason) {
        this.player = player;
        this.reason = reason;
        this.created = System.currentTimeMillis();
    }

    public String getPlayer() {
        return player;
    }

    public String getReason() {
        return reason;
    }

    public long getCreated() {
        return created;
    }
}
