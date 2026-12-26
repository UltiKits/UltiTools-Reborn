package com.ultikits.testfixtures.livereplacement.ledger;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.annotations.Unique;

@Table("ledger_seat")
@Unique("place")
public class Seat extends BaseDataEntity<String> {
    private static final long serialVersionUID = 1L;

    @Column("place")
    private String place;

    public String getPlace() {
        return place;
    }

    public void setPlace(String place) {
        this.place = place;
    }
}
