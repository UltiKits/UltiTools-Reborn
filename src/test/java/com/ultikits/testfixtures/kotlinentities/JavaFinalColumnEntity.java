package com.ultikits.testfixtures.kotlinentities;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;

/**
 * A Java entity with a final column field, deliberately the shape the Kotlin validator refuses.
 * Java entities are not inspected, so registering this one must keep working unchanged.
 */
@Table("ulti_java_final_column")
public class JavaFinalColumnEntity extends BaseDataEntity<String> {

    @Column("label")
    private final String label = "";

    public JavaFinalColumnEntity() {
        // The data operator uses this constructor when reading rows.
    }

    public String getLabel() {
        return label;
    }
}
