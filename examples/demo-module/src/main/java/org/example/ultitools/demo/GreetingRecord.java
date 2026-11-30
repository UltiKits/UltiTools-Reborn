package org.example.ultitools.demo;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;

@Table("ulti_demo_greetings")
public final class GreetingRecord extends BaseDataEntity<String> {
    @Column("recipient")
    private String recipient;

    public GreetingRecord() {
        // The data operator uses this constructor when reading rows.
    }

    public GreetingRecord(String recipient) {
        this.recipient = recipient;
    }

    public String getRecipient() {
        return recipient;
    }
}
