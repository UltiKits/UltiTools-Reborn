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
    @com.google.gson.annotations.SerializedName("ordinal_no")
    private int ordinal;
    @Column(value = "step_id", type = "VARCHAR(96)")
    @com.google.gson.annotations.SerializedName("step_id")
    private String stepId;
    @Column(value = "table_name", type = "VARCHAR(64)")
    @com.google.gson.annotations.SerializedName("table_name")
    private String table;

    StepRecord() { }

    int ordinal() {
        return ordinal;
    }

    void check(DataStepRunner plan, int position) {
        if (format != 1 || !plan.owner().equals(owner) || ordinal != position || !key(owner, ordinal).equals(getId())
                || position > plan.steps().size() || !plan.steps().get(position - 1).matches(stepId, table)) {
            throw new IllegalStateException("Unknown or invalid data step " + stepId + " at " + position);
        }
    }

    StepRecord(String owner, int ordinal, DataConversion<?, ?> step) {
        setId(key(owner, ordinal));
        this.format = 1;
        this.owner = owner;
        this.ordinal = ordinal;
        this.stepId = step.id;
        this.table = step.table;
    }

    static String key(String owner, int ordinal) {
        return ResourceHashSidecar.sha256(owner.getBytes(StandardCharsets.UTF_8)) + "-" + ordinal;
    }
}
