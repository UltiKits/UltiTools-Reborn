package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.utils.ResourceHashSidecar;
import java.nio.charset.StandardCharsets;

// Persisted fields are read reflectively by the ORM.
@SuppressWarnings("PMD.SingularField")
@Table(StepRecord.TABLE)
final class StepRecord extends BaseDataEntity<String> {
    static final String TABLE = "ultitools_data_steps";

    @Column(value = "format", type = "INT")
    private int format;
    @Column("owner")
    private String owner;
    @Column(value = "ordinal_no", type = "INT")
    private int ordinal;
    @Column(value = "step_id", type = "VARCHAR(96)")
    private String stepId;

    StepRecord(String owner, int ordinal, String stepId) {
        setId(key(owner, ordinal));
        this.format = 1;
        this.owner = owner;
        this.ordinal = ordinal;
        this.stepId = stepId;
    }

    static String key(String owner, int ordinal) {
        return ResourceHashSidecar.sha256(owner.getBytes(StandardCharsets.UTF_8)) + "-" + ordinal;
    }
}
